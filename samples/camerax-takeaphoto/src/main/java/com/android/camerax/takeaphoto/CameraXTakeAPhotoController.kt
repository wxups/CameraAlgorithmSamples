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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.LifecycleOwner
import com.android.camera.core.image.decodeOrientedJpeg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private const val TAG = "CameraXController"

// "50M" class sensors expose 8160x6120 / 8192x6144 etc.; accept anything >= 48 megapixels.
private const val ULTRA_HIGH_RES_MIN_PIXELS = 48_000_000L

@Composable
fun rememberCameraXTakeAPhotoController(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    isFrontCamera: Boolean,
    params: PostProcessParams,
    onPhotoCaptured: (Bitmap, ByteArray?, Int) -> Unit,
): CameraXTakeAPhotoController {
    val latestOnPhotoCaptured by rememberUpdatedState(onPhotoCaptured)
    val latestParams by rememberUpdatedState(params)
    return remember(context, lifecycleOwner, isFrontCamera) {
        CameraXTakeAPhotoController(
            context,
            lifecycleOwner,
            isFrontCamera,
            params = { latestParams },
            onPhotoCaptured = { bitmap, compareJpeg, rotation ->
                latestOnPhotoCaptured(bitmap, compareJpeg, rotation)
            },
        )
    }
}

@Stable
class CameraXTakeAPhotoController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    val isFrontCamera: Boolean,
    private val params: () -> PostProcessParams,
    private val onPhotoCaptured: (Bitmap, ByteArray?, Int) -> Unit,
) {
    private val appContext = context.applicationContext

    private val providerScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    var surfaceRequest: SurfaceRequest? by mutableStateOf(null)
        private set

    private var cameraControl: CameraControl? = null
    private var cameraProvider: ProcessCameraProvider? = null

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    // Owns the native algorithm handle; every call below runs on cameraExecutor so init,
    // processing, and uninit are serialized on one thread.
    private val postProcessor = ImagePostProcessor()

    // setBufferFormat(YUV_420_888) makes the in-memory takePicture(executor, callback)
    // path deliver three-plane YUV buffers; the default would be single-plane JPEG.
    // Rebuilt per openCamera so the resolution target can follow the active lens; the last
    // rotation set from the Screen is re-applied to every rebuild.
    private var targetRotation = Surface.ROTATION_0
    private var imageCapture = buildImageCapture(null)

    private val preview =
        Preview.Builder().build().apply {
            setSurfaceProvider { request ->
                surfaceRequest = request
            }
        }

    fun openCamera() {
        // Idempotent: repeated ON_CREATE/ON_RESUME keep the existing handle.
        cameraExecutor.execute { postProcessor.init() }
        providerScope.launch {
            val provider = ProcessCameraProvider.getInstance(appContext).await()
            cameraProvider = provider

            val lensFacing =
                if (isFrontCamera) {
                    CameraSelector.LENS_FACING_FRONT
                } else {
                    CameraSelector.LENS_FACING_BACK
                }

            val cameraSelector =
                CameraSelector
                    .Builder()
                    .requireLensFacing(lensFacing)
                    .build()

            val ultraHighResSize = findUltraHighResSize(provider, cameraSelector)
            imageCapture = buildImageCapture(ultraHighResSize)

            try {
                provider.unbindAll()
                val camera =
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageCapture,
                    )
                cameraControl = camera.cameraControl
            } catch (exc: Exception) {
                Log.e(TAG, "Use case binding failed", exc)
                if (ultraHighResSize != null) {
                    // A listed 50M size can still be unbindable alongside Preview on this
                    // device; fall back to the default resolution and retry once.
                    imageCapture = buildImageCapture(null)
                    try {
                        provider.unbindAll()
                        val camera =
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                cameraSelector,
                                preview,
                                imageCapture,
                            )
                        cameraControl = camera.cameraControl
                    } catch (retryExc: Exception) {
                        Log.e(TAG, "Default-resolution rebinding failed", retryExc)
                    }
                }
            }
        }
    }

    private fun buildImageCapture(targetSize: Size?): ImageCapture =
        ImageCapture
            .Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setBufferFormat(ImageFormat.YUV_420_888)
            .apply {
                if (targetSize != null) {
                    setResolutionSelector(
                        ResolutionSelector
                            .Builder()
                            // 50M sizes usually sit in the slow (>20fps) high-resolution
                            // list on BURST_CAPTURE devices; this mode lets CameraX pick them.
                            .setAllowedResolutionMode(
                                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE,
                            ).setResolutionStrategy(
                                ResolutionStrategy(
                                    targetSize,
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                ),
                            ).build(),
                    )
                }
            }.build()
            .also { it.targetRotation = targetRotation }

    /**
     * Largest >= 48MP size present in both the YUV_420_888 and JPEG output lists of the active
     * lens (the capture pipeline needs YUV, the intersection keeps it a real photo size), or
     * null when the lens has no such size and the default resolution should be kept.
     *
     * Both the regular and the high-resolution (slower than 20fps) output lists are consulted:
     * on BURST_CAPTURE devices the framework hides sizes like 8192x6144 from getOutputSizes()
     * and only reports them through getHighResolutionOutputSizes().
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun findUltraHighResSize(
        provider: ProcessCameraProvider,
        cameraSelector: CameraSelector,
    ): Size? {
        val size =
            runCatching {
                val camera2Info = Camera2CameraInfo.from(provider.getCameraInfo(cameraSelector))
                val streamMap =
                    camera2Info.getCameraCharacteristic(
                        CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
                    ) ?: return@runCatching null
                val yuvSizes = allOutputSizes(streamMap, ImageFormat.YUV_420_888)
                val jpegSizes = allOutputSizes(streamMap, ImageFormat.JPEG).toSet()
                Log.i(
                    TAG,
                    "Stream sizes: yuvMax=${yuvSizes.maxByOrNull { it.width.toLong() * it.height }}" +
                        ", jpegMax=${jpegSizes.maxByOrNull { it.width.toLong() * it.height }}",
                )
                yuvSizes
                    .filter {
                        it in jpegSizes && it.width.toLong() * it.height >= ULTRA_HIGH_RES_MIN_PIXELS
                    }.maxByOrNull { it.width.toLong() * it.height }
            }.onFailure {
                Log.w(TAG, "Ultra-high-res size query failed", it)
            }.getOrNull()
        Log.i(TAG, "Ultra-high-res capture target: ${size ?: "none, using default resolution"}")
        return size
    }

    /** Regular plus high-resolution output sizes; the latter list is null without BURST_CAPTURE. */
    private fun allOutputSizes(
        streamMap: StreamConfigurationMap,
        format: Int,
    ): List<Size> =
        streamMap.getOutputSizes(format).orEmpty().toList() +
            streamMap.getHighResolutionOutputSizes(format).orEmpty()

    fun updateTargetRotation(rotation: Int) {
        targetRotation = rotation
        imageCapture.targetRotation = rotation
        preview.targetRotation = rotation
    }

    fun takePicture() {
        imageCapture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        // YUV -> NV21 -> algorithm (in place) -> JPEG, all on the camera executor.
                        val result = postProcessor.processToJpeg(image, params())
                        val rotationDegrees = image.imageInfo.rotationDegrees
                        val bitmap =
                            decodeOrientedJpeg(
                                result.processedJpeg,
                                rotationDegrees,
                                mirror = isFrontCamera,
                            )
                        onPhotoCaptured(bitmap, result.compareJpeg, rotationDegrees)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exception.message}", exception)
                }
            },
        )
    }

    fun focus(
        surfaceCoords: Offset,
        width: Float,
        height: Float,
    ) {
        val factory = SurfaceOrientedMeteringPointFactory(width, height)
        val point = factory.createPoint(surfaceCoords.x, surfaceCoords.y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build()
        cameraControl?.startFocusAndMetering(action)
    }

    fun closeCamera() {
        cameraProvider?.unbindAll()
    }

    fun release() {
        closeCamera()
        providerScope.cancel()
        // Queue uninit behind any in-flight capture on the same single thread, then stop
        // accepting work: FIFO ordering guarantees release never races processing.
        cameraExecutor.execute { postProcessor.release() }
        cameraExecutor.shutdown()
    }
}
