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
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.camera.core.camerax.CameraXPreview
import com.android.camera.core.display.rememberDisplayRotation
import com.android.camera.core.permissions.CameraPermissions
import com.android.camera.coreui.controls.CameraControlsBar
import com.android.camera.coreui.controls.CameraSwitchButton
import com.android.camera.coreui.controls.ScrimIconButton
import com.android.camera.coreui.controls.ShutterButton
import com.android.camera.coreui.controls.ValueSlider
import com.android.camera.coreui.feedback.ObserveSaveEvents
import com.android.camera.coreui.overlay.FocusIndicator
import com.android.camera.coreui.overlay.RuleOfThirdsGrid
import com.android.camera.coreui.overlay.SettingsHeader
import com.android.camera.coreui.overlay.SettingsOverlay
import com.android.camera.coreui.overlay.ViewfinderTopBar
import com.android.camera.coreui.preview.CapturedImagePreview
import com.android.camera.coreui.scaffold.CameraApi
import com.android.camera.coreui.scaffold.CameraSampleScaffold
import com.android.camera.coreui.state.ErrorView
import com.android.camera.coreui.state.LoadingView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun CameraXTakeAPhotoScreen(
    viewModel: CameraXTakeAPhotoViewModel =
        hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val onBack = { backDispatcher?.onBackPressed() ?: Unit }

    LaunchedEffect(Unit) { viewModel.initialize() }

    ObserveSaveEvents(viewModel.events)

    CameraSampleScaffold(permissions = CameraPermissions.PHOTO, api = CameraApi.CAMERAX) {
        when (val state = uiState) {
            CameraXTakeAPhotoUiState.Initial -> {
                LoadingView()
            }

            is CameraXTakeAPhotoUiState.Error -> {
                ErrorView(errorMessage = state.errorMessage, onRetry = viewModel::resetError)
            }

            // One shared CapturingContent call site for both Capturing and PhotoCaptured so the
            // controller persists across the transition instead of being disposed/recreated.
            else -> {
                val isFrontCamera =
                    (state as? CameraXTakeAPhotoUiState.PhotoCaptured)?.isFrontCamera
                        ?: (state as CameraXTakeAPhotoUiState.Capturing).isFrontCamera
                val params =
                    (state as? CameraXTakeAPhotoUiState.Capturing)?.params ?: PostProcessParams()
                CapturingContent(
                    isFrontCamera = isFrontCamera,
                    params = params,
                    onUpdateParams = viewModel::updateParams,
                    onPhotoCaptured = viewModel::processImage,
                    onSwapCamera = viewModel::swapCamera,
                    onBack = onBack,
                )
                if (state is CameraXTakeAPhotoUiState.PhotoCaptured) {
                    // Pre-decode the compare original off the main thread so a press shows it
                    // instantly; until it is ready the button stays hidden.
                    val configuration = LocalConfiguration.current
                    val minSidePx =
                        with(LocalDensity.current) {
                            minOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx()
                        }
                    val compareBitmap by produceState<Bitmap?>(null, state.compareJpeg) {
                        value =
                            state.compareJpeg?.let { jpeg ->
                                withContext(Dispatchers.Default) {
                                    decodeCompareBitmap(
                                        jpeg,
                                        state.rotationDegrees,
                                        mirror = state.isFrontCamera,
                                        minSidePx = minSidePx,
                                    )
                                }
                            }
                    }
                    CapturedImagePreview(
                        bitmap = state.photoBitmap,
                        onRetake = viewModel::resetToCamera,
                        onDone = { viewModel.saveAndFinish(onBack) },
                        compareBitmap = compareBitmap,
                        // Long-pressing Done additionally saves the untouched original; only
                        // offered when this capture actually produced compare data.
                        onDoneLongPress =
                            if (state.compareJpeg != null) {
                                { viewModel.saveAndFinish(onBack, includeCompare = true) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.CapturingContent(
    isFrontCamera: Boolean,
    params: PostProcessParams,
    onUpdateParams: (PostProcessParams) -> Unit,
    onPhotoCaptured: (Bitmap, ByteArray?, Int) -> Unit,
    onSwapCamera: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller =
        rememberCameraXTakeAPhotoController(
            context = context,
            lifecycleOwner = lifecycleOwner,
            isFrontCamera = isFrontCamera,
            params = params,
            onPhotoCaptured = onPhotoCaptured,
        )
    val displayRotation = rememberDisplayRotation()
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var settingsVisible by remember { mutableStateOf(false) }

    LaunchedEffect(displayRotation, controller) {
        controller.updateTargetRotation(displayRotation)
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_CREATE, Lifecycle.Event.ON_RESUME -> {
                        controller.openCamera()
                    }

                    Lifecycle.Event.ON_PAUSE -> {
                        controller.closeCamera()
                    }

                    else -> {}
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }

    controller.surfaceRequest?.let { request ->
        CameraXPreview(
            surfaceRequest = request,
            onTapToFocus = { surfaceCoords, width, height ->
                controller.focus(surfaceCoords, width, height)
            },
            onFocusTap = { focusPoint = it },
        )
    }

    RuleOfThirdsGrid()
    FocusIndicator(tapOffset = focusPoint)

    ViewfinderTopBar(
        title = stringResource(R.string.takeaphoto_title),
        onClose = onBack,
        actions = {
            ScrimIconButton(
                onClick = { settingsVisible = true },
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.takeaphoto_settings),
            )
        },
    )

    CameraControlsBar(
        modifier = Modifier.align(Alignment.BottomCenter),
        endSlot = { CameraSwitchButton(onClick = onSwapCamera) },
        center = { ShutterButton(onClick = controller::takePicture) },
    )

    SettingsOverlay(visible = settingsVisible, onDismiss = { settingsVisible = false }) {
        SettingsHeader(text = stringResource(R.string.takeaphoto_settings_header))

        ValueSlider(
            label = stringResource(R.string.takeaphoto_noise_label),
            value = params.noiseLevel.toFloat(),
            onValueChange = { onUpdateParams(params.copy(noiseLevel = it.roundToInt())) },
            valueRange = 0f..100f,
            valueLabel = params.noiseLevel.toString(),
        )

        Spacer(modifier = Modifier.height(8.dp))

        ValueSlider(
            label = stringResource(R.string.takeaphoto_ee_label),
            value = params.eeLevel.toFloat(),
            onValueChange = { onUpdateParams(params.copy(eeLevel = it.roundToInt())) },
            valueRange = 0f..100f,
            valueLabel = params.eeLevel.toString(),
        )

        Spacer(modifier = Modifier.height(8.dp))

        ValueSlider(
            label = stringResource(R.string.takeaphoto_light_label),
            value = params.lightLevel.toFloat(),
            onValueChange = { onUpdateParams(params.copy(lightLevel = it.roundToInt())) },
            valueRange = 0f..100f,
            valueLabel = params.lightLevel.toString(),
        )

        Spacer(modifier = Modifier.height(8.dp))

        ValueSlider(
            label = stringResource(R.string.takeaphoto_saturation_label),
            value = params.saturation,
            onValueChange = { onUpdateParams(params.copy(saturation = it)) },
            valueRange = 0f..5f,
            valueLabel = "%.1f".format(params.saturation),
        )

        Spacer(modifier = Modifier.height(8.dp))

        ValueSlider(
            label = stringResource(R.string.takeaphoto_contrast_label),
            value = params.contrast,
            onValueChange = { onUpdateParams(params.copy(contrast = it)) },
            valueRange = 0f..5f,
            valueLabel = "%.1f".format(params.contrast),
        )
    }
}
