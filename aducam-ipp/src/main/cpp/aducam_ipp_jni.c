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
#include <string.h>
#include <android/log.h>

#include "ImagePostProcessingInterface.h"

#define LOG_TAG "AducamIPP-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

/* Result codes shared with ImagePostProcess.java. */
#define IPP_RESULT_OK 0
#define IPP_RESULT_INVALID_INPUT 1
#define IPP_RESULT_NOT_INITIALIZED 2
#define IPP_RESULT_UNSUPPORTED_FORMAT 3

/* aducam family ImageFormat.NV21.value; the FTZ UTILS_TYPE_* values differ and
 * must never be passed through directly. */
#define ADU_FORMAT_NV21 4

/* The FTZ handle lives in the Java object's _id field (aducam family pattern). */
static jlong get_handle(JNIEnv *env, jobject thiz) {
    jclass cls = (*env)->GetObjectClass(env, thiz);
    jfieldID fid = (*env)->GetFieldID(env, cls, "_id", "J");
    if (fid == NULL) return 0;
    return (*env)->GetLongField(env, thiz, fid);
}

static void set_handle(JNIEnv *env, jobject thiz, jlong handle) {
    jclass cls = (*env)->GetObjectClass(env, thiz);
    jfieldID fid = (*env)->GetFieldID(env, cls, "_id", "J");
    if (fid == NULL) return;
    (*env)->SetLongField(env, thiz, fid, handle);
}

/* Common init tail for the file-path entry: blank input becomes NULL, which
 * this FTZ build accepts by initializing in demo mode (watermarked output).
 * Idempotent while initialized. */
static jint init_handle(JNIEnv *env, jobject thiz, const char *license) {
    if (get_handle(env, thiz) != 0) return IPP_RESULT_OK;
    void *handle = IPPInitByLicenseFile(license != NULL && license[0] != '\0' ? license : NULL);
    set_handle(env, thiz, (jlong) (intptr_t) handle);
    LOGI("IPPInitByLicenseFile -> %p", handle);
    return handle != NULL ? IPP_RESULT_OK : IPP_RESULT_INVALID_INPUT;
}

JNIEXPORT jint JNICALL
Java_com_abupdate_aducam_ipp_ImagePostProcess_init(
        JNIEnv *env, jobject thiz, jstring licensePath) {
    const char *path = licensePath != NULL
                       ? (*env)->GetStringUTFChars(env, licensePath, NULL) : NULL;
    jint ret = init_handle(env, thiz, path);
    if (path != NULL) (*env)->ReleaseStringUTFChars(env, licensePath, path);
    return ret;
}

JNIEXPORT jint JNICALL
Java_com_abupdate_aducam_ipp_ImagePostProcess_initByContent(
        JNIEnv *env, jobject thiz, jstring licenseContent) {
    if (get_handle(env, thiz) != 0) return IPP_RESULT_OK;
    const char *content = licenseContent != NULL
                          ? (*env)->GetStringUTFChars(env, licenseContent, NULL) : NULL;
    /* FTZ's content parser dereferences its argument unconditionally
     * (parseLicenseByText -> strlen), so NULL/empty must never reach it. */
    if (content == NULL || content[0] == '\0') {
        if (content != NULL) (*env)->ReleaseStringUTFChars(env, licenseContent, content);
        LOGW("initByContent: empty license content rejected");
        return IPP_RESULT_INVALID_INPUT;
    }
    void *handle = IPPInitByLicenseContent(content);
    (*env)->ReleaseStringUTFChars(env, licenseContent, content);
    set_handle(env, thiz, (jlong) (intptr_t) handle);
    LOGI("IPPInitByLicenseContent -> %p", handle);
    return handle != NULL ? IPP_RESULT_OK : IPP_RESULT_INVALID_INPUT;
}

/*
 * Processes a packed NV21 frame in place: GetByteArrayElements -> IPPSetParam +
 * IPPProcess -> ReleaseByteArrayElements(JNI_OK) writes the pixels back into the
 * Java array. Every error path returns before touching the array.
 */
JNIEXPORT jint JNICALL
Java_com_abupdate_aducam_ipp_ImagePostProcess_process(
        JNIEnv *env, jobject thiz,
        jint format, jint width, jint height, jbyteArray yuv,
        jint noise_level, jint ee_level, jint light_level,
        jfloat saturation, jfloat contrast) {
    void *algo = (void *) (intptr_t) get_handle(env, thiz);
    if (algo == NULL) {
        LOGW("process: must call init successfully before processing");
        return IPP_RESULT_NOT_INITIALIZED;
    }
    if (format != ADU_FORMAT_NV21) {
        LOGW("process: unsupported format %d (only NV21 is enabled)", format);
        return IPP_RESULT_UNSUPPORTED_FORMAT;
    }
    if (yuv == NULL || width <= 0 || height <= 0 || (width & 1) || (height & 1)) {
        LOGE("process: null array or invalid dimensions (%dx%d)", width, height);
        return IPP_RESULT_INVALID_INPUT;
    }
    const int y_size = width * height;
    const int nv21_size = y_size * 3 / 2;
    if ((*env)->GetArrayLength(env, yuv) < nv21_size) {
        LOGE("process: array too small (%d < %d)",
             (int) (*env)->GetArrayLength(env, yuv), nv21_size);
        return IPP_RESULT_INVALID_INPUT;
    }

    jbyte *data = (*env)->GetByteArrayElements(env, yuv, NULL);
    if (data == NULL) {
        LOGE("process: GetByteArrayElements failed");
        return IPP_RESULT_INVALID_INPUT;
    }

    SIPPParam param;
    memset(&param, 0, sizeof(param));
    param.iNoiseLevel = noise_level;
    param.iEELevel = ee_level;
    param.iLightLevel = light_level;
    param.fSaturation = saturation;
    param.fContrast = contrast;
    IPPSetParam(algo, param);

    SutilsImginfo info;
    memset(&info, 0, sizeof(info));
    info.format = UTILS_TYPE_NV21;
    info.width = (unsigned int) width;
    info.height = (unsigned int) height;
    info.pPlane[0] = (unsigned char *) data;
    info.pPitch[0] = (unsigned int) width;
    info.pPlane[1] = (unsigned char *) data + y_size;
    info.pPitch[1] = (unsigned int) width;
    int ret = IPPProcess(algo, &info);
    // IPPProcess' return convention is undocumented; the shipping integration
    // treats completion as success, so keep that behavior and only log it.
    LOGI("IPPProcess %dx%d noise=%d ee=%d light=%d sat=%.2f contrast=%.2f ret=%d",
         width, height, noise_level, ee_level, light_level, saturation, contrast, ret);

    (*env)->ReleaseByteArrayElements(env, yuv, data, JNI_OK);
    return IPP_RESULT_OK;
}

JNIEXPORT jint JNICALL
Java_com_abupdate_aducam_ipp_ImagePostProcess_uninit(JNIEnv *env, jobject thiz) {
    void *algo = (void *) (intptr_t) get_handle(env, thiz);
    if (algo != NULL) {
        IPPUninit(algo);
        set_handle(env, thiz, 0);
        LOGI("IPPUninit %p", algo);
    }
    return IPP_RESULT_OK;
}
