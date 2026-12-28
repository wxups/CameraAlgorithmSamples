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

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.Stable
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val TAG = "ImagePostProcessor"
private const val JPEG_QUALITY = 100

/**
 * JPEG outputs of one capture. [compareJpeg] holds the untouched original for the hold-to-compare
 * review affordance; it is null whenever the algorithm is bypassed (original == processed).
 */
class ProcessingResult(
    val processedJpeg: ByteArray,
    val compareJpeg: ByteArray?,
)

/**
 * Owns the native FTZ post-processing handle. All methods must be called on the controller's
 * single camera executor so init, per-capture processing, and uninit are strictly serialized.
 *
 * Degradation ladder:
 * - native libs unavailable (unsupported ABI): pure-Kotlin NV21 repack, no algorithm.
 * - libs loaded but init failed (e.g. invalid license): planes pass through untouched.
 * - handle valid: IPPSetParam + IPPProcess modify the plane buffers in place (zero copy
 *   when the HAL memory is already contiguous NV21, otherwise native repack + write-back),
 *   so native modifications are immediately visible on the JVM side.
 * In every case [processToJpeg] returns processed JPEG bytes (plus an optional untouched compare
 * JPEG) so the capture flow never breaks.
 */
@Stable
class ImagePostProcessor {
    private var handle: Long = 0L

    /**
     * Initializes the algorithm from a license file path (empty = no license yet, the
     * native layer passes NULL). Idempotent: a live handle is kept as-is.
     */
    fun init(licenseFilePath: String = "") {
        if (!nativeLibLoaded) {
            Log.w(TAG, "init: native libs unavailable, captures will bypass the algorithm")
            return
        }
        if (handle != 0L) return
        handle = nativeInit(licenseFilePath)
        if (handle == 0L) {
            Log.w(TAG, "init: algorithm init failed (license file empty/invalid), captures will bypass it")
        } else {
            Log.i(TAG, "init: algorithm ready (handle=$handle)")
        }
    }

    /**
     * Converts a YUV_420_888 capture to NV21, optionally runs the algorithm, and encodes JPEG.
     * When the algorithm is active, an untouched NV21 snapshot is encoded to a second JPEG
     * before [nativeProcess] overwrites the planes; both encodes run serially on this thread.
     * Does not close [image]; the caller owns closing it.
     */
    fun processToJpeg(
        image: ImageProxy,
        params: PostProcessParams,
    ): ProcessingResult {
        val width = image.width
        val height = image.height
        // Snapshot first: nativeProcess rewrites the plane buffers in place.
        val compareJpeg =
            if (nativeLibLoaded && handle != 0L) {
                encodeJpeg(repackNv21(image), width, height)
            } else {
                null
            }
        val nv21 =
            if (nativeLibLoaded) {
                val result =
                    nativeProcess(
                        handle,
                        image.planes[0].buffer,
                        image.planes[1].buffer,
                        image.planes[2].buffer,
                        width,
                        height,
                        image.planes[0].rowStride,
                        image.planes[1].rowStride,
                        image.planes[1].pixelStride,
                        params.noiseLevel,
                        params.eeLevel,
                        params.lightLevel,
                        params.saturation,
                        params.contrast,
                    )
                if (result == 1) {
                    // Contiguous NV21 processed in place: one bulk copy for the YuvImage encoder.
                    val yBuffer = image.planes[0].buffer
                    yBuffer.position(0)
                    ByteArray(width * height * 3 / 2).also { yBuffer.get(it) }
                } else {
                    // 0: planes written back (or bypassed); -1: native failed, planes untouched.
                    repackNv21(image)
                }
            } else {
                repackNv21(image)
            }
        val jpeg = encodeJpeg(nv21, width, height)
        Log.i(
            TAG,
            "processToJpeg: ${width}x$height, algorithm=${handle != 0L}, " +
                "jpeg=${jpeg.size}B, compare=${compareJpeg?.size ?: 0}B",
        )
        return ProcessingResult(jpeg, compareJpeg)
    }

    /** Releases the native handle. Safe to call when never initialized. */
    fun release() {
        if (handle != 0L) {
            nativeUninit(handle)
            Log.i(TAG, "release: algorithm handle $handle released")
            handle = 0L
        }
    }

    private fun encodeJpeg(
        nv21: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), JPEG_QUALITY, out)
        return out.toByteArray()
    }

    /** Pure-Kotlin YUV_420_888 -> NV21 fallback for devices without the native libraries. */
    private fun repackNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val nv21 = ByteArray(ySize * 3 / 2)

        val yPlane = image.planes[0]
        val yBuffer = yPlane.buffer
        for (row in 0 until height) {
            yBuffer.position(row * yPlane.rowStride)
            yBuffer.get(nv21, row * width, width)
        }

        val uPlane = image.planes[1]
        val uBuffer = uPlane.buffer
        val vBuffer = image.planes[2].buffer
        var offset = ySize
        for (row in 0 until height / 2) {
            val rowBase = row * uPlane.rowStride
            for (col in 0 until width / 2) {
                val index = rowBase + col * uPlane.pixelStride
                nv21[offset++] = vBuffer.get(index)
                nv21[offset++] = uBuffer.get(index)
            }
        }
        return nv21
    }

    private external fun nativeInit(licenseFilePath: String): Long

    /** Returns 1 = contiguous NV21 in place, 0 = repack/write-back (or bypass), -1 = failure. */
    private external fun nativeProcess(
        handle: Long,
        yPlane: ByteBuffer,
        uPlane: ByteBuffer,
        vPlane: ByteBuffer,
        width: Int,
        height: Int,
        yRowStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
        noiseLevel: Int,
        eeLevel: Int,
        lightLevel: Int,
        saturation: Float,
        contrast: Float,
    ): Int

    private external fun nativeUninit(handle: Long)

    companion object {
        private val nativeLibLoaded: Boolean =
            runCatching {
                // Loading the algorithm lib resolves libFTZCommonUtils.so and libcrypto.so
                // from the same APK lib directory via its DT_NEEDED entries.
                System.loadLibrary("FTZPostProcess")
                System.loadLibrary("ippjni")
            }.onFailure {
                Log.w(TAG, "Native post-processing libs unavailable: ${it.message}")
            }.isSuccess
    }
}
