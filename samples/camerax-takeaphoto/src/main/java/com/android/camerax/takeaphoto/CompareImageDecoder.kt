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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log

private const val TAG = "CompareImageDecoder"

/**
 * Decodes the untouched compare JPEG downsampled so both sides stay at or above [minSidePx]
 * (the screen's short side, enough for any fit-to-screen rendering), then applies the same
 * rotation/mirror as `decodeOrientedJpeg` to match the processed photo's orientation.
 * Runs off the main thread; returns null when the bytes cannot be decoded.
 */
internal fun decodeCompareBitmap(
    jpeg: ByteArray,
    rotationDegrees: Int,
    mirror: Boolean,
    minSidePx: Int,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    // Largest power-of-two sample that keeps both sides at or above the screen's short side.
    var sampleSize = 1
    while (bounds.outWidth / (sampleSize * 2) >= minSidePx &&
        bounds.outHeight / (sampleSize * 2) >= minSidePx
    ) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return null
    Log.i(
        TAG,
        "decodeCompareBitmap: ${decoded.width}x${decoded.height}, sampleSize=$sampleSize, " +
            "rotation=$rotationDegrees, mirror=$mirror",
    )
    if (rotationDegrees == 0 && !mirror) return decoded
    val matrix =
        Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
    return Bitmap
        .createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        .also { oriented -> if (oriented !== decoded) decoded.recycle() }
}

/**
 * Full-resolution variant used when saving the original to the gallery: no downsampling, same
 * rotation/mirror as the processed photo. The bitmap is transient; the caller should recycle it
 * once persisted.
 */
internal fun decodeCompareBitmapFullSize(
    jpeg: ByteArray,
    rotationDegrees: Int,
    mirror: Boolean,
): Bitmap? =
    // Int.MAX_VALUE can never be reached by the sample-size loop, so it forces inSampleSize = 1.
    decodeCompareBitmap(jpeg, rotationDegrees, mirror, minSidePx = Int.MAX_VALUE)
