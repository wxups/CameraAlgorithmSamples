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
import com.abupdate.aducam.ipp.ImagePostProcess
import java.io.ByteArrayOutputStream
import com.abupdate.aducam.ipp.ImageFormat as IppImageFormat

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
 * Adapter over the standalone aducam-ipp SDK. All methods must be called on the controller's
 * single camera executor so init, per-capture processing, and uninit are strictly serialized.
 *
 * Degradation ladder:
 * - SDK class loading fails (unsupported ABI): pure-Kotlin NV21 repack, no algorithm.
 * - SDK loaded but init failed (e.g. invalid license): frames pass through untouched.
 * - algorithm ready: the repacked NV21 array is processed in place by the SDK.
 * In every case [processToJpeg] returns processed JPEG bytes (plus an optional untouched compare
 * JPEG) so the capture flow never breaks.
 */
@Stable
class ImagePostProcessor {
    private var sdk: ImagePostProcess? = null
    private var algorithmReady = false

    /**
     * Initializes the algorithm from a license file path. With no license (empty
     * path) the FTZ library runs in demo mode: processing is applied but the
     * output carries a DEMO watermark. Idempotent: a ready algorithm is kept as-is.
     */
    fun init(licenseFilePath: String = "") {
        if (sdk == null) {
            sdk =
                try {
                    ImagePostProcess()
                } catch (t: Throwable) {
                    // Static initializer throws ExceptionInInitializerError on unsupported ABIs.
                    Log.w(TAG, "init: aducam-ipp unavailable, captures will bypass the algorithm", t)
                    null
                }
        }
        val sdk = sdk ?: return
        if (algorithmReady) return
        algorithmReady = sdk.init(licenseFilePath) == ImagePostProcess.RESULT_OK
        if (!algorithmReady) {
            Log.w(TAG, "init: algorithm init failed (license file empty/invalid), captures will bypass it")
        } else {
            Log.i(TAG, "init: algorithm ready")
        }
    }

    /**
     * Converts a YUV_420_888 capture to NV21, optionally runs the algorithm, and encodes JPEG.
     * When the algorithm is active, the untouched NV21 array is encoded to a second JPEG
     * before the SDK rewrites it in place; both encodes run serially on this thread.
     * Does not close [image]; the caller owns closing it.
     */
    fun processToJpeg(
        image: ImageProxy,
        params: PostProcessParams,
    ): ProcessingResult {
        val width = image.width
        val height = image.height
        val nv21 = repackNv21(image)
        val activeSdk = if (algorithmReady) sdk else null
        // Snapshot first: the SDK processes the array in place.
        val compareJpeg = activeSdk?.let { encodeJpeg(nv21, width, height) }
        if (activeSdk != null) {
            activeSdk.setParam(
                params.noiseLevel,
                params.eeLevel,
                params.lightLevel,
                params.saturation,
                params.contrast,
            )
            val result = activeSdk.process(IppImageFormat.NV21, width, height, nv21)
            if (result != ImagePostProcess.RESULT_OK) {
                Log.w(TAG, "processToJpeg: SDK returned $result, frame left untouched")
            }
        }
        val jpeg = encodeJpeg(nv21, width, height)
        Log.i(
            TAG,
            "processToJpeg: ${width}x$height, algorithm=$algorithmReady, " +
                "jpeg=${jpeg.size}B, compare=${compareJpeg?.size ?: 0}B",
        )
        return ProcessingResult(jpeg, compareJpeg)
    }

    /** Releases the SDK handle. Safe to call when never initialized. */
    fun release() {
        val sdk = sdk ?: return
        if (algorithmReady) {
            sdk.uninit()
            algorithmReady = false
            Log.i(TAG, "release: algorithm handle released")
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

    /** YUV_420_888 -> packed NV21 honoring the plane strides; the SDK's required input layout. */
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
}
