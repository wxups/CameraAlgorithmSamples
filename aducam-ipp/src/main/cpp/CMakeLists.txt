# Copyright 2026 The Android Open Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

cmake_minimum_required(VERSION 3.22.1)
project(aducam_ipp_jni C)

# Prebuilt FTZ post-processing algorithm; its DT_NEEDED entries pull in
# libFTZCommonUtils.so and libcrypto.so from the same jniLibs directory.
add_library(FTZPostProcess SHARED IMPORTED)
set_target_properties(FTZPostProcess PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libFTZPostProcess.so)

add_library(aducam_ipp_jni SHARED aducam_ipp_jni.c)
target_include_directories(aducam_ipp_jni PRIVATE include)
target_link_libraries(aducam_ipp_jni FTZPostProcess log)
