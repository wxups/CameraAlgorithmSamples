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
 * FTZ image post-processing SDK entry point (aducam family JNI pattern).
 *
 * <p>Lifecycle: {@link #init} (or {@link #initByContent}) once, {@link #setParam}
 * any time, {@link #process} per frame, {@link #uninit} to release. All calls on
 * one instance must be serialized by the caller (e.g. a single camera executor).
 *
 * <p>The class loads {@code aducam_ipp_jni}, whose DT_NEEDED entries pull in the
 * algorithm libraries. On unsupported ABIs class initialization fails with a
 * catchable error ({@code ExceptionInInitializerError} caused by
 * {@code UnsatisfiedLinkError}); catch it and fall back to unprocessed output.
 *
 * <p>Only arm64-v8a and armeabi-v7a are shipped.
 */
public class ImagePostProcess {

    static {
        System.loadLibrary("aducam_ipp_jni");
    }

    /** Success; the frame was processed in place. */
    public static final int RESULT_OK = 0;
    /** Invalid input (null array, non-positive/odd dimensions, length mismatch, invalid license). */
    public static final int RESULT_INVALID_INPUT = 1;
    /** {@link #init} has not succeeded yet. */
    public static final int RESULT_NOT_INITIALIZED = 2;
    /** The format is not enabled in this SDK version (only NV21 for now). */
    public static final int RESULT_UNSUPPORTED_FORMAT = 3;

    /** Native algorithm handle; read/written from JNI. Kept by consumer-rules.pro. */
    private long _id;

    private final ProcessParams params = new ProcessParams();

    /**
     * Initializes the algorithm from a license file path. Idempotent while
     * initialized. An empty/null path is passed to the algorithm as NULL; this
     * FTZ build then initializes in demo mode (output carries a DEMO watermark).
     *
     * @return {@link #RESULT_OK} on success, non-zero on failure.
     */
    public native int init(String licensePath);

    /**
     * Initializes the algorithm from license content held in memory (no file
     * needed). Idempotent while initialized. Empty/null content returns
     * {@link #RESULT_INVALID_INPUT} without calling the algorithm (the native
     * content parser does not accept NULL).
     *
     * @return {@link #RESULT_OK} on success, non-zero on failure.
     */
    public native int initByContent(String licenseContent);

    /**
     * Sets tuning parameters applied to every subsequent {@link #process} call.
     * May be called before {@link #init}.
     *
     * @param noiseLevel noise reduction, 0-100 (default 30)
     * @param eeLevel edge enhancement, 0-100 (default 0)
     * @param lightLevel brightening, 0-100 (default 0)
     * @param saturation multiplier 0-5, 1.0 leaves the image unchanged
     * @param contrast multiplier 0-5, 1.0 leaves the image unchanged
     */
    public void setParam(int noiseLevel, int eeLevel, int lightLevel, float saturation, float contrast) {
        params.set(noiseLevel, eeLevel, lightLevel, saturation, contrast);
    }

    /**
     * Processes a packed YUV frame in place; on {@link #RESULT_OK} the array
     * holds the processed pixels. Error results never modify the array.
     *
     * @param format pixel layout; only {@link ImageFormat#NV21} is enabled
     * @param width frame width in pixels, positive and even
     * @param height frame height in pixels, positive and even
     * @param yuv packed frame, at least {@code width * height * 3 / 2} bytes for NV21
     * @return {@link #RESULT_OK}, {@link #RESULT_INVALID_INPUT},
     *         {@link #RESULT_NOT_INITIALIZED} or {@link #RESULT_UNSUPPORTED_FORMAT}
     */
    public int process(ImageFormat format, int width, int height, byte[] yuv) {
        if (_id == 0) {
            return RESULT_NOT_INITIALIZED;
        }
        if (format == null) {
            return RESULT_INVALID_INPUT;
        }
        int check = params.validate(format.value, width, height, yuv);
        if (check != RESULT_OK) {
            return check;
        }
        return process(format.value, width, height, yuv,
                params.noiseLevel, params.eeLevel, params.lightLevel,
                params.saturation, params.contrast);
    }

    private native int process(int format, int width, int height, byte[] yuv,
            int noiseLevel, int eeLevel, int lightLevel, float saturation, float contrast);

    /**
     * Releases the native handle. Safe when never initialized; the instance can
     * be initialized again afterwards.
     */
    public native int uninit();
}
