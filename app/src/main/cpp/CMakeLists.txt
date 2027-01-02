cmake_minimum_required(VERSION 3.22.1)

project("nova_whisper" C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Pinned upstream whisper.cpp submodule (tag v1.9.6, commit 96ec4d9823e9d0211944172da35f9f29134af990)
set(WHISPER_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp")
if(NOT EXISTS "${WHISPER_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Pinned whisper.cpp submodule not found at ${WHISPER_CPP_DIR}. Run: git submodule update --init --depth 1")
endif()

# Build whisper & ggml statically into a single libnova_whisper.so for predictable loading & R8 safety
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

# Disable unnecessary whisper.cpp artifacts and optional external dependencies
set(WHISPER_BUILD_IS_DEV OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(WHISPER_COREML OFF CACHE BOOL "" FORCE)
set(WHISPER_OPENVINO OFF CACHE BOOL "" FORCE)
set(WHISPER_VITISAI OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)

# Phase 1D.4B: selectable ARM64 ISA variant passed ONLY to ggml-cpu.
# nova_whisper (containing the runtime getauxval() safety guard) stays on the
# portable android-28 baseline so older ARMv8.0 CPUs can never hit SIGILL.
set(NOVA_ARM_VARIANT "arm0" CACHE STRING "ARM64 optimization variant: arm0|arm1|arm2|arm3")
string(TOLOWER "${NOVA_ARM_VARIANT}" NOVA_ARM_VARIANT_LOWER)

set(NOVA_GGML_ARM_ARCH "")
set(NOVA_ARM_VARIANT_LABEL "ARM-0 (portable)")
set(NOVA_ARM_BACKEND_LABEL "CPU (ggml portable arm64)")
set(NOVA_ARM_COMPILED_OPTS "NEON, FMA, FP16_FORMAT_IEEE")
set(NOVA_ARM_REQ_FP16 0)
set(NOVA_ARM_REQ_DOTPROD 0)
set(NOVA_ARM_REQ_I8MM 0)

if(NOVA_ARM_VARIANT_LOWER STREQUAL "arm0")
    # Portable ARMv8-A baseline (default)
elseif(NOVA_ARM_VARIANT_LOWER STREQUAL "arm1")
    set(NOVA_GGML_ARM_ARCH "armv8.2-a+fp16")
    set(NOVA_ARM_VARIANT_LABEL "ARM-1 (armv8.2-a+fp16)")
    set(NOVA_ARM_BACKEND_LABEL "CPU (ggml armv8.2-a+fp16)")
    set(NOVA_ARM_COMPILED_OPTS "NEON, FMA, FP16_FORMAT_IEEE, FP16_VA")
    set(NOVA_ARM_REQ_FP16 1)
elseif(NOVA_ARM_VARIANT_LOWER STREQUAL "arm2")
    set(NOVA_GGML_ARM_ARCH "armv8.2-a+fp16+dotprod")
    set(NOVA_ARM_VARIANT_LABEL "ARM-2 (armv8.2-a+fp16+dotprod)")
    set(NOVA_ARM_BACKEND_LABEL "CPU (ggml armv8.2-a+fp16+dotprod)")
    set(NOVA_ARM_COMPILED_OPTS "NEON, FMA, FP16_FORMAT_IEEE, FP16_VA, DOTPROD")
    set(NOVA_ARM_REQ_FP16 1)
    set(NOVA_ARM_REQ_DOTPROD 1)
elseif(NOVA_ARM_VARIANT_LOWER STREQUAL "arm3")
    set(NOVA_GGML_ARM_ARCH "armv8.2-a+fp16+dotprod+i8mm")
    set(NOVA_ARM_VARIANT_LABEL "ARM-3 (armv8.2-a+fp16+dotprod+i8mm)")
    set(NOVA_ARM_BACKEND_LABEL "CPU (ggml armv8.2-a+fp16+dotprod+i8mm)")
    set(NOVA_ARM_COMPILED_OPTS "NEON, FMA, FP16_FORMAT_IEEE, FP16_VA, DOTPROD, I8MM")
    set(NOVA_ARM_REQ_FP16 1)
    set(NOVA_ARM_REQ_DOTPROD 1)
    set(NOVA_ARM_REQ_I8MM 1)
else()
    message(FATAL_ERROR "Unsupported NOVA_ARM_VARIANT='${NOVA_ARM_VARIANT}'. Expected arm0, arm1, arm2, or arm3.")
endif()

message(STATUS "Nova ARM variant: ${NOVA_ARM_VARIANT_LABEL} (GGML_CPU_ARM_ARCH='${NOVA_GGML_ARM_ARCH}')")

# CPU-only build; disable OpenMP, accelerators, tests, and examples
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "${NOVA_GGML_ARM_ARCH}" CACHE STRING "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
set(GGML_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_CPU ON CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_HEXAGON OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_BLAS OFF CACHE BOOL "" FORCE)
set(GGML_RPC OFF CACHE BOOL "" FORCE)
set(GGML_SYCL OFF CACHE BOOL "" FORCE)
set(GGML_WEBGPU OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

add_subdirectory(
    "${WHISPER_CPP_DIR}"
    "${CMAKE_CURRENT_BINARY_DIR}/whisper_cpp"
    EXCLUDE_FROM_ALL
)

add_library(
    nova_whisper
    SHARED
    whisper_engine.cpp
    nova_whisper_jni.cpp
)

target_include_directories(
    nova_whisper
    PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${WHISPER_CPP_DIR}/include"
    "${WHISPER_CPP_DIR}/ggml/include"
)

target_compile_definitions(
    nova_whisper
    PRIVATE
    NOVA_WHISPER_PINNED_TAG="v1.9.6"
    NOVA_WHISPER_PINNED_COMMIT="96ec4d9823e9d0211944172da35f9f29134af990"
    NOVA_ARM_VARIANT_LABEL="${NOVA_ARM_VARIANT_LABEL}"
    NOVA_ARM_BACKEND_LABEL="${NOVA_ARM_BACKEND_LABEL}"
    NOVA_ARM_COMPILED_OPTS="${NOVA_ARM_COMPILED_OPTS}"
    NOVA_ARM_REQ_FP16=${NOVA_ARM_REQ_FP16}
    NOVA_ARM_REQ_DOTPROD=${NOVA_ARM_REQ_DOTPROD}
    NOVA_ARM_REQ_I8MM=${NOVA_ARM_REQ_I8MM}
)

# Enforce portable visibility and 16 KB ELF LOAD segment alignment for Android 16+
target_compile_options(
    nova_whisper
    PRIVATE
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
)

target_link_options(
    nova_whisper
    PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
)

find_library(LOG_LIB log)

target_link_libraries(
    nova_whisper
    PRIVATE
    whisper
    ggml
    ${LOG_LIB}
)


# Validate the actual compiler environment of ggml-cpu, not the portable JNI target.
if(TARGET ggml-cpu)
    target_sources(ggml-cpu PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/nova_isa_check.cpp")
    target_compile_definitions(ggml-cpu PRIVATE
        NOVA_CHECK_FP16=${NOVA_ARM_REQ_FP16}
        NOVA_CHECK_DOTPROD=${NOVA_ARM_REQ_DOTPROD}
        NOVA_CHECK_I8MM=${NOVA_ARM_REQ_I8MM})
elseif(NOT NOVA_ARM_VARIANT_LOWER STREQUAL "arm0")
    message(FATAL_ERROR "Cannot validate tuned GGML build: ggml-cpu target missing")
endif()
