# Builds whisper.cpp (MIT licence) and a small JNI bridge for on-device transcription.
cmake_minimum_required(VERSION 3.22.1)
project(podcastplayer_whisper C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Whisper is unusably slow without optimisation, so debug APKs get an optimised build too.
if (NOT CMAKE_BUILD_TYPE STREQUAL "Release")
    set(CMAKE_BUILD_TYPE Release)
endif()

include(FetchContent)

# Pinned to the v1.9.6 release commit. Set WHISPER_SOURCE_DIR to build from a local checkout instead.
set(WHISPER_SOURCE_DIR "" CACHE PATH "Local whisper.cpp checkout (optional)")
if (WHISPER_SOURCE_DIR)
    FetchContent_Declare(whisper SOURCE_DIR ${WHISPER_SOURCE_DIR})
else()
    FetchContent_Declare(
        whisper
        GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
        GIT_TAG 96ec4d9823e9d0211944172da35f9f29134af990 # v1.9.6
        GIT_SHALLOW FALSE
    )
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Half-precision and dot-product instructions: every recent phone chip has them.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif()

FetchContent_MakeAvailable(whisper)

add_library(podcastplayer_whisper SHARED whisper_jni.c)
target_link_libraries(podcastplayer_whisper PRIVATE whisper)
if (ANDROID)
    find_library(LOG_LIB log)
    target_link_libraries(podcastplayer_whisper PRIVATE ${LOG_LIB})
    target_link_options(podcastplayer_whisper PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
endif()
