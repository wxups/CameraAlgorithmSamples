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

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>

#include "ImagePostProcessingInterface.h"

#define LOG_TAG "IPPJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

JNIEXPORT jlong JNICALL
Java_com_android_camerax_takeaphoto_ImagePostProcessor_nativeInit(
        JNIEnv *env, jobject thiz, jstring licenseFile) {
    (void) thiz;
    const char *path = (*env)->GetStringUTFChars(env, licenseFile, NULL);
    // Blank path means "no license file yet": pass NULL so the SDK fails fast and
    // the Kotlin side degrades to pass-through captures.
    void *handle = IPPInitByLicenseFile(path != NULL && path[0] != '\0' ? path : NULL);
    (*env)->ReleaseStringUTFChars(env, licenseFile, path);
    LOGI("IPPInitByLicenseFile -> %p", handle);
    return (jlong) (intptr_t) handle;
}

/*
 * Processes the YUV_420_888 capture in place so native modifications are immediately
 * visible in the JVM-side plane ByteBuffers. Returns:
 *   1  plane memory is already contiguous NV21: IPPProcess runs directly on the Y plane
 *      buffer, zero copy;
 *   0  padded/planar layout: repack into a scratch NV21 buffer, process, then write the
 *      result back into the original planes honoring their strides (no-op bypass when
 *      the algorithm handle is null);
 *  -1  invalid input or allocation failure; the planes are left untouched and Kotlin
 *      falls back to its own repack.
 */
JNIEXPORT jint JNICALL
Java_com_android_camerax_takeaphoto_ImagePostProcessor_nativeProcess(
        JNIEnv *env, jobject thiz, jlong handle,
        jobject y_plane, jobject u_plane, jobject v_plane,
        jint width, jint height,
        jint y_row_stride, jint uv_row_stride, jint uv_pixel_stride,
        jint noise_level, jint ee_level, jint light_level,
        jfloat saturation, jfloat contrast) {
    (void) thiz;
    uint8_t *y = (*env)->GetDirectBufferAddress(env, y_plane);
    uint8_t *u = (*env)->GetDirectBufferAddress(env, u_plane);
    uint8_t *v = (*env)->GetDirectBufferAddress(env, v_plane);
    if (y == NULL || u == NULL || v == NULL || width <= 0 || height <= 0 ||
        (width & 1) || (height & 1)) {
        LOGE("nativeProcess: invalid planes or odd dimensions (%dx%d)", width, height);
        return -1;
    }

    const int y_size = width * height;
    const int nv21_size = y_size * 3 / 2;
    const jlong y_cap = (*env)->GetDirectBufferCapacity(env, y_plane);
    const jlong uv_cap = (*env)->GetDirectBufferCapacity(env, u_plane);
    const jlong v_cap = (*env)->GetDirectBufferCapacity(env, v_plane);
    const jlong y_need = (jlong) y_row_stride * (height - 1) + width;
    const jlong uv_need = (jlong) uv_row_stride * (height / 2 - 1) +
                          (jlong) (width / 2 - 1) * uv_pixel_stride + 1;
    if (y_cap < y_need || uv_cap < uv_need || v_cap < uv_need) {
        LOGE("nativeProcess: plane buffers too small (%lld/%lld/%lld)",
             (long long) y_cap, (long long) uv_cap, (long long) v_cap);
        return -1;
    }

    void *algo = (void *) (intptr_t) handle;

    // Fast path: the HAL already delivered contiguous NV21 (no padding, VU interleaved
    // right after Y with V first). Process directly on the image memory, zero copy.
    if (y_row_stride == width && uv_row_stride == width && uv_pixel_stride == 2 &&
        v == y + y_size && u == v + 1 && y_cap >= nv21_size) {
        if (algo != NULL) {
            SIPPParam param;
            memset(&param, 0, sizeof(param));
            param.iNoiseLevel = noise_level;
            param.iEELevel = ee_level;
            param.iLightLevel = light_level;
            param.fSaturation = saturation;
            param.fContrast = contrast;
            IPPSetParam(algo, param);
            LOGI("IPPSetParam noise=%d ee=%d light=%d sat=%.2f contrast=%.2f",
                 noise_level, ee_level, light_level, saturation, contrast);

            SutilsImginfo info;
            memset(&info, 0, sizeof(info));
            info.format = UTILS_TYPE_NV21;
            info.width = (unsigned int) width;
            info.height = (unsigned int) height;
            info.pPlane[0] = y;
            info.pPitch[0] = (unsigned int) width;
            info.pPlane[1] = y + y_size;
            info.pPitch[1] = (unsigned int) width;
            int ret = IPPProcess(algo, &info);
            LOGI("IPPProcess %dx%d in-place ret=%d", width, height, ret);
        }
        return 1;
    }

    // Slow path: repack honoring strides, process on scratch, write back into the planes.
    if (algo == NULL) {
        // Bypass: nothing to modify, Kotlin will repack the untouched planes itself.
        return 0;
    }
    uint8_t *nv21 = (uint8_t *) malloc((size_t) nv21_size);
    if (nv21 == NULL) {
        LOGE("nativeProcess: malloc(%d) failed", nv21_size);
        return -1;
    }

    // Y: strip row padding.
    for (int row = 0; row < height; row++) {
        memcpy(nv21 + row * width, y + (size_t) row * y_row_stride, (size_t) width);
    }
    // VU interleaved at half resolution, honoring the UV plane strides.
    uint8_t *vu = nv21 + y_size;
    for (int row = 0; row < height / 2; row++) {
        const uint8_t *u_row = u + (size_t) row * uv_row_stride;
        const uint8_t *v_row = v + (size_t) row * uv_row_stride;
        uint8_t *vu_row = vu + row * width;
        for (int col = 0; col < width / 2; col++) {
            vu_row[col * 2] = v_row[col * uv_pixel_stride];
            vu_row[col * 2 + 1] = u_row[col * uv_pixel_stride];
        }
    }

    SIPPParam param;
    memset(&param, 0, sizeof(param));
    param.iNoiseLevel = noise_level;
    param.iEELevel = ee_level;
    param.iLightLevel = light_level;
    param.fSaturation = saturation;
    param.fContrast = contrast;
    IPPSetParam(algo, param);
    LOGI("IPPSetParam noise=%d ee=%d light=%d sat=%.2f contrast=%.2f",
         noise_level, ee_level, light_level, saturation, contrast);

    SutilsImginfo info;
    memset(&info, 0, sizeof(info));
    info.format = UTILS_TYPE_NV21;
    info.width = (unsigned int) width;
    info.height = (unsigned int) height;
    info.pPlane[0] = nv21;
    info.pPitch[0] = (unsigned int) width;
    info.pPlane[1] = vu;
    info.pPitch[1] = (unsigned int) width;
    int ret = IPPProcess(algo, &info);
    LOGI("IPPProcess %dx%d scratch ret=%d", width, height, ret);

    // Write the processed pixels back so the JVM-side buffers see the result.
    for (int row = 0; row < height; row++) {
        memcpy(y + (size_t) row * y_row_stride, nv21 + row * width, (size_t) width);
    }
    for (int row = 0; row < height / 2; row++) {
        uint8_t *u_row = u + (size_t) row * uv_row_stride;
        uint8_t *v_row = v + (size_t) row * uv_row_stride;
        const uint8_t *vu_row = vu + row * width;
        for (int col = 0; col < width / 2; col++) {
            v_row[col * uv_pixel_stride] = vu_row[col * 2];
            u_row[col * uv_pixel_stride] = vu_row[col * 2 + 1];
        }
    }
    free(nv21);
    return 0;
}

JNIEXPORT void JNICALL
Java_com_android_camerax_takeaphoto_ImagePostProcessor_nativeUninit(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    void *algo = (void *) (intptr_t) handle;
    if (algo != NULL) {
        IPPUninit(algo);
        LOGI("IPPUninit %p", algo);
    }
}
