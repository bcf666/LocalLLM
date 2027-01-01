cmake_minimum_required(VERSION 3.22)
project(LocalLLM LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# ---------------------------------------------------------------------------
# llama.cpp (pinned commit b4900) is placed at app/src/main/cpp/llama.cpp
# ---------------------------------------------------------------------------
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

# Spec switch -DLLAMA_VULKAN=ON maps to the actual ggml option at commit b4900.
if (LLAMA_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
endif()

# Android NDK ships vulkan.h but not the C++ vulkan.hpp / SPIRV-Headers files
# required by ggml-vulkan. Provide matching Khronos headers plus a minimal
# SPIRV-Headers CMake config so find_package(SPIRV-Headers CONFIG) succeeds.
include_directories(BEFORE ${CMAKE_CURRENT_SOURCE_DIR}/third_party)
set(SPIRV-Headers_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/SPIRV-Headers" CACHE PATH "" FORCE)

# Android 15+/16 16 KB page-size devices require ELF LOAD segments aligned to
# 16384 bytes. Apply to every shared library produced by this build.
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

# arm64-v8a has NEON as an architectural baseline; no x86-specific flags are used.
add_subdirectory(llama.cpp)

add_library(llama_jni SHARED llama_jni.cpp vulkan_probe.cpp)

target_include_directories(llama_jni PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml/include)

target_compile_features(llama_jni PRIVATE cxx_std_17)
target_compile_options(llama_jni PRIVATE -Wall -Wextra -fexceptions -frtti)

if (GGML_VULKAN)
    find_package(Vulkan QUIET)
    target_compile_definitions(llama_jni PRIVATE LOCALLLM_VULKAN=1)
    if (Vulkan_FOUND)
        target_link_libraries(llama_jni PRIVATE Vulkan::Vulkan)
    else()
        target_link_libraries(llama_jni PRIVATE vulkan)
    endif()
else()
    target_compile_definitions(llama_jni PRIVATE LOCALLLM_VULKAN=0)
endif()

target_link_libraries(llama_jni PRIVATE
        llama
        ggml
        android
        log)
