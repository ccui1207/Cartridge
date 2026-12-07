cmake_minimum_required(VERSION 3.22.1)

project(cartridge LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT ANDROID)
    message(FATAL_ERROR "Cartridge native build is Android-only (arm64-v8a).")
endif()

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "Cartridge builds arm64-v8a only, got '${ANDROID_ABI}'.")
endif()

# Repo root is app/src/main/cpp/../../../..
set(CARTRIDGE_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../..")
set(LLAMA_SRC "${CARTRIDGE_ROOT}/third_party/llama.cpp")

if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp is not checked out at:\n  ${LLAMA_SRC}\n"
        "From the repo root:\n"
        "  git submodule update --init --recursive third_party/llama.cpp")
endif()

# arm64-v8a already requires NEON. Do not pass a global -march: that would
# raise the baseline and drop older phones. KleidiAI inside the single CPU
# backend picks dotprod / i8mm at runtime when the SoC has them.
#
# GGML_BACKEND_DL is left OFF on purpose. Upstream discovers backend modules
# by scanning /proc/self/exe, which on Android is app_process, not the
# nativeLibraryDir. A normal shared libggml-cpu.so linked via DT_NEEDED is
# loaded by the Android linker instead.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
# Library only. tools/CMakeLists.txt is not added; llama.cpp adds tools/mtmd
# when LLAMA_BUILD_MTMD is ON and the tools tree is OFF. No ffmpeg on Android.
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)

# Android 15+ devices may use 16 KB pages. Apply this to llama/ggml too.
add_link_options(-Wl,-z,max-page-size=16384)

add_subdirectory("${LLAMA_SRC}" llama-build)

add_library(cartridge SHARED
    jni_bridge.cpp
    "${CARTRIDGE_ROOT}/cpp/LlamaEngine.cpp")

target_include_directories(cartridge PRIVATE
    "${CARTRIDGE_ROOT}/cpp"
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include")

# Direct DT_NEEDED edges for the llama, mtmd and ggml shared libraries.
target_link_libraries(cartridge PRIVATE
    llama
    mtmd
    ggml
    ggml-cpu
    ggml-base
    android
    log)

target_compile_options(cartridge PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
    -O3
    -fvisibility=hidden)
