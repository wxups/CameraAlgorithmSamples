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
package com.android.camera.coreui.preview

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.android.camera.core.image.downscaleForDisplay
import com.android.camera.coreui.R
import com.android.camera.coreui.overlay.ViewfinderTopBar
import com.android.camera.coreui.widget.VideoPlayer

/**
 * Full-screen Material 3 review of a captured still: a circular back button, a translucent pill
 * showing the image dimensions, and a Material 3 Retake / Done action bar. [onRetake] returns to
 * the viewfinder; [onDone] leaves the sample.
 *
 * When [compareBitmap] is provided, a small hold-to-compare button appears above the action bar:
 * pressing it shows [compareBitmap] (e.g. the unprocessed original), releasing or cancelling the
 * gesture restores [bitmap]. With the default null the review is unchanged.
 *
 * [onDoneLongPress] optionally makes Done long-pressable (e.g. save the original alongside the
 * processed photo); a short tap still runs [onDone]. With the default null Done is a plain button.
 */
@Composable
fun CapturedImagePreview(
    bitmap: Bitmap,
    onRetake: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    compareBitmap: Bitmap? = null,
    onDoneLongPress: (() -> Unit)? = null,
) {
    var showCompare by remember(compareBitmap) { mutableStateOf(false) }
    val sourceBitmap = if (showCompare && compareBitmap != null) compareBitmap else bitmap
    // Full-resolution 50MP bitmaps exceed the hardware Canvas draw limit; show a scaled copy
    // while the dimension pill and saving keep using the original.
    val displayedBitmap = remember(sourceBitmap) { sourceBitmap.downscaleForDisplay() }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black),
    ) {
        Image(
            bitmap = displayedBitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.captured_photo_description),
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )

        ViewfinderTopBar(
            title = stringResource(R.string.review_dimensions, bitmap.width, bitmap.height),
            onClose = onDone,
            closeIcon = Icons.AutoMirrored.Rounded.ArrowBack,
            showApiBadge = false,
        )

        ReviewActionsBar(
            onRetake = onRetake,
            onDone = onDone,
            onDoneLongPress = onDoneLongPress,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        )

        if (compareBitmap != null) {
            HoldToCompareButton(
                onPressChange = { showCompare = it },
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 20.dp, bottom = 100.dp),
            )
        }
    }
}

/**
 * Circular scrim icon button matching the viewfinder controls, but driven by press-and-hold:
 * [onPressChange] receives true on press and false on release or gesture cancellation.
 */
@Composable
private fun HoldToCompareButton(
    onPressChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnPressChange by rememberUpdatedState(onPressChange)
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier =
            modifier
                .size(44.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            latestOnPressChange(true)
                            tryAwaitRelease()
                            latestOnPressChange(false)
                        },
                    )
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Compare,
                contentDescription = stringResource(R.string.review_hold_to_compare),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ReviewActionsBar(
    onRetake: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onDoneLongPress: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = onRetake,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.review_retake),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (onDoneLongPress == null) {
            Button(
                onClick = onDone,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp),
            ) {
                DoneButtonContent()
            }
        } else {
            // A Material Button's internal clickable consumes taps before any outer gesture
            // detector, so the long-press variant is a look-alike Surface driven by a single
            // combinedClickable (which also suppresses the click after a long press).
            Surface(
                shape = ButtonDefaults.shape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .combinedClickable(onClick = onDone, onLongClick = onDoneLongPress),
            ) {
                DoneButtonContent()
            }
        }
    }
}

@Composable
private fun DoneButtonContent(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.review_done),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/**
 * Full-screen review of a captured video using the shared [VideoPlayer]. The player is created for
 * the supplied [uri], loops, and is released automatically when this leaves composition.
 */
@Composable
fun CapturedVideoPreview(
    uri: Uri,
    onRetake: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val player =
        remember(uri) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(uri))
                repeatMode = Player.REPEAT_MODE_ONE
                prepare()
                playWhenReady = true
            }
        }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black),
    ) {
        VideoPlayer(player = player)

        ViewfinderTopBar(
            title = null,
            onClose = onDone,
            closeIcon = Icons.AutoMirrored.Rounded.ArrowBack,
            showApiBadge = false,
        )

        ReviewActionsBar(
            onRetake = onRetake,
            onDone = onDone,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        )
    }
}
