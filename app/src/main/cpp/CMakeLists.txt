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

# Vulkan is optional. A CPU-only tree never passes CARTRIDGE_ENABLE_VULKAN=ON.
# dd3417bd builds vulkan-shaders-gen with a host toolchain when cross-compiling
# (GGML_VULKAN_SHADERS_GEN_TOOLCHAIN). The NDK sysroot has vulkan.h and
# libvulkan.so, while vulkan.hpp / glslc / SPIRV-Headers come from the SDK.
option(CARTRIDGE_ENABLE_VULKAN "Compile the ggml Vulkan backend into Cartridge" OFF)
set(CARTRIDGE_VULKAN_HEADERS "" CACHE PATH "Directory that contains vulkan/vulkan.hpp")
set(CARTRIDGE_GLSLC "" CACHE FILEPATH "Host glslc executable")
set(CARTRIDGE_VULKAN_LIBRARY "" CACHE FILEPATH "Android libvulkan.so")
set(CARTRIDGE_VULKAN_SDK "" CACHE PATH "Vulkan SDK prefix")
set(CARTRIDGE_HOST_C "" CACHE FILEPATH "Host C compiler for vulkan-shaders-gen")
set(CARTRIDGE_HOST_CXX "" CACHE FILEPATH "Host C++ compiler for vulkan-shaders-gen")

if(CARTRIDGE_ENABLE_VULKAN)
    if(NOT EXISTS "${CARTRIDGE_VULKAN_HEADERS}/vulkan/vulkan.hpp")
        message(FATAL_ERROR
            "CARTRIDGE_ENABLE_VULKAN=ON but vulkan.hpp is missing at ${CARTRIDGE_VULKAN_HEADERS}")
    endif()
    if(NOT EXISTS "${CARTRIDGE_GLSLC}")
        message(FATAL_ERROR "CARTRIDGE_ENABLE_VULKAN=ON but glslc was not found: ${CARTRIDGE_GLSLC}")
    endif()
    if(NOT EXISTS "${CARTRIDGE_VULKAN_LIBRARY}")
        message(FATAL_ERROR
            "CARTRIDGE_ENABLE_VULKAN=ON but libvulkan.so was not found: ${CARTRIDGE_VULKAN_LIBRARY}")
    endif()
    # /usr/include is an implicit host include, so CMake drops -I/usr/include and
    # the Android clang never sees vulkan.hpp. Stage the headers inside the build tree.
    set(_cartridge_vk_stage "${CMAKE_BINARY_DIR}/cartridge-vulkan-headers")
    file(MAKE_DIRECTORY "${_cartridge_vk_stage}")
    file(COPY "${CARTRIDGE_VULKAN_HEADERS}/vulkan" DESTINATION "${_cartridge_vk_stage}")
    if(EXISTS "${CARTRIDGE_VULKAN_HEADERS}/vk_video")
        file(COPY "${CARTRIDGE_VULKAN_HEADERS}/vk_video" DESTINATION "${_cartridge_vk_stage}")
    endif()
    if(EXISTS "${CARTRIDGE_VULKAN_HEADERS}/spirv")
        file(COPY "${CARTRIDGE_VULKAN_HEADERS}/spirv" DESTINATION "${_cartridge_vk_stage}")
    endif()
    set(Vulkan_INCLUDE_DIR "${_cartridge_vk_stage}" CACHE PATH "" FORCE)
    set(GGML_VULKAN_SPIRV_INCLUDE_DIR "${_cartridge_vk_stage}" CACHE PATH "" FORCE)
    set(Vulkan_LIBRARY "${CARTRIDGE_VULKAN_LIBRARY}" CACHE FILEPATH "" FORCE)
    set(Vulkan_GLSLC_EXECUTABLE "${CARTRIDGE_GLSLC}" CACHE FILEPATH "" FORCE)
    if(CARTRIDGE_VULKAN_SDK)
        list(APPEND CMAKE_PREFIX_PATH "${CARTRIDGE_VULKAN_SDK}")
    endif()
    if(CMAKE_CROSSCOMPILING)
        if(NOT EXISTS "${CARTRIDGE_HOST_C}" OR NOT EXISTS "${CARTRIDGE_HOST_CXX}")
            message(FATAL_ERROR
                "CARTRIDGE_ENABLE_VULKAN=ON needs a host compiler so vulkan-shaders-gen is not built with the NDK target.")
        endif()
        set(_cartridge_host_toolchain "${CMAKE_BINARY_DIR}/cartridge-host-toolchain.cmake")
        file(WRITE "${_cartridge_host_toolchain}"
"set(CMAKE_SYSTEM_NAME ${CMAKE_HOST_SYSTEM_NAME})
set(CMAKE_C_COMPILER \"${CARTRIDGE_HOST_C}\")
set(CMAKE_CXX_COMPILER \"${CARTRIDGE_HOST_CXX}\")
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE NEVER)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
")
        set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${_cartridge_host_toolchain}" CACHE FILEPATH "" FORCE)
        message(STATUS "Cartridge vulkan-shaders-gen toolchain: ${GGML_VULKAN_SHADERS_GEN_TOOLCHAIN}")
    endif()
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
    message(STATUS "Cartridge Vulkan backend: ON")
    message(STATUS "Cartridge Vulkan headers: ${CARTRIDGE_VULKAN_HEADERS}")
    message(STATUS "Cartridge Vulkan glslc: ${CARTRIDGE_GLSLC}")
    message(STATUS "Cartridge Vulkan library: ${CARTRIDGE_VULKAN_LIBRARY}")
else()
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
    message(STATUS "Cartridge Vulkan backend: OFF")
endif()

# Android 15+ devices may use 16 KB pages. Apply this to llama/ggml too.
add_link_options(-Wl,-z,max-page-size=16384)

add_subdirectory("${LLAMA_SRC}" llama-build)

# Reproducible, submodule-clean patch for selective MoE expert caching, fast K-quant
# repacking, and runtime ARMv8.2+dotprod+i8mm+fp16 dispatch (ARMv8.0-A phones stay safe).
set(CARTRIDGE_GGML_GEN_DIR "${CMAKE_BINARY_DIR}/cartridge-ggml")
set(CARTRIDGE_LLAMA_SRC "${LLAMA_SRC}")
set(CARTRIDGE_GEN_DIR "${CARTRIDGE_GGML_GEN_DIR}")
include("${CARTRIDGE_ROOT}/cmake/PatchGgmlCpu.cmake")

get_target_property(_cartridge_cpu_srcs ggml-cpu SOURCES)
set(_cartridge_cpu_new_srcs "")
foreach(_src IN LISTS _cartridge_cpu_srcs)
    string(REPLACE "\\" "/" _src_norm "${_src}")
    if(_src_norm MATCHES "(^|/)ggml-cpu/repack\\.cpp$")
        list(APPEND _cartridge_cpu_new_srcs "${CARTRIDGE_GGML_GEN_DIR}/repack_patched.cpp")
    elseif(_src_norm MATCHES "(^|/)ggml-cpu/ggml-cpu\\.c$")
        list(APPEND _cartridge_cpu_new_srcs "${CARTRIDGE_GGML_GEN_DIR}/ggml-cpu_patched.c")
    else()
        list(APPEND _cartridge_cpu_new_srcs "${_src}")
    endif()
endforeach()
set_target_properties(ggml-cpu PROPERTIES SOURCES "${_cartridge_cpu_new_srcs}")

# Compile the ARMv8.2+dotprod+i8mm+fp16 repack kernels in their own target so
# CMake always applies -march strictly to this TU (never to the rest of libggml-cpu.so).
add_library(cartridge-arm-i8mm OBJECT "${CARTRIDGE_GGML_GEN_DIR}/arch_arm_repack_i8mm.cpp")
target_compile_options(cartridge-arm-i8mm PRIVATE
    -march=armv8.2-a+dotprod+i8mm+fp16
    -O3
    -DNDEBUG
    -fPIC
    -fvisibility=hidden)
target_include_directories(cartridge-arm-i8mm PRIVATE
    "${CARTRIDGE_ROOT}/cpp"
    "${LLAMA_SRC}/ggml/include"
    "${LLAMA_SRC}/ggml/src"
    "${LLAMA_SRC}/ggml/src/ggml-cpu")
target_compile_definitions(cartridge-arm-i8mm PRIVATE GGML_BACKEND_BUILD GGML_SHARED)

target_sources(ggml-cpu PRIVATE
    "${CARTRIDGE_ROOT}/cpp/ArmCpuFeatures.cpp"
    "${CARTRIDGE_ROOT}/cpp/ExpertCache.cpp"
    $<TARGET_OBJECTS:cartridge-arm-i8mm>)

target_include_directories(ggml-cpu PRIVATE
    "${CARTRIDGE_ROOT}/cpp"
    "${LLAMA_SRC}/ggml/src/ggml-cpu")
target_link_libraries(ggml-cpu PRIVATE log)

# The pinned llama.cpp has no model parameter for mmap read-ahead. Limit the
# linker's wrappers to libllama and opt in only during large CPU loads.
target_sources(llama PRIVATE "${CARTRIDGE_ROOT}/cpp/PagedModel.cpp")
target_link_options(llama PRIVATE
    "-Wl,--wrap=posix_fadvise"
    "-Wl,--wrap=mmap"
    "-Wl,--wrap=posix_madvise")

add_library(cartridge SHARED
    jni_bridge.cpp
    "${CARTRIDGE_ROOT}/cpp/GgufInspector.cpp"
    "${CARTRIDGE_ROOT}/cpp/MemoryBudget.cpp"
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

if(CARTRIDGE_ENABLE_VULKAN)
    if(TARGET Vulkan::Vulkan)
        set_target_properties(Vulkan::Vulkan PROPERTIES
            IMPORTED_LOCATION "${CARTRIDGE_VULKAN_LIBRARY}"
            INTERFACE_INCLUDE_DIRECTORIES "${_cartridge_vk_stage}")
    endif()
    if(TARGET SPIRV-Headers::SPIRV-Headers)
        set_property(TARGET SPIRV-Headers::SPIRV-Headers
            PROPERTY INTERFACE_INCLUDE_DIRECTORIES "${_cartridge_vk_stage}")
    endif()
    target_include_directories(ggml-vulkan SYSTEM PRIVATE "${_cartridge_vk_stage}")
    target_link_libraries(cartridge PRIVATE ggml-vulkan)
    target_compile_definitions(cartridge PRIVATE CARTRIDGE_HAS_VULKAN=1)
else()
    target_compile_definitions(cartridge PRIVATE CARTRIDGE_HAS_VULKAN=0)
endif()

target_compile_options(cartridge PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
    -O3
    -fvisibility=hidden)
