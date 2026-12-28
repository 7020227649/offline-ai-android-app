cmake_minimum_required(VERSION 3.22.1)
project("offlineai_llama")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Point LLAMA_DIR to your cloned llama.cpp source directory:
#   git clone https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
set(LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp" CACHE PATH "Path to llama.cpp")

if(EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    # Build statically with OpenMP disabled so libofflineai_llama.so has zero
    # missing runtime .so dependencies (e.g. libomp.so) on Android 10+.
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)

    # Optimize even in debug APKs so on-device inference stays responsive.
    if(NOT CMAKE_BUILD_TYPE STREQUAL "Release")
        add_compile_options(-O2)
    endif()

    add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build")

    add_library(offlineai_llama SHARED offlineai_llama.cpp)
    target_include_directories(offlineai_llama PRIVATE "${LLAMA_DIR}/include" "${LLAMA_DIR}/ggml/include")
    target_link_libraries(offlineai_llama llama log android)
else()
    message(WARNING "llama.cpp not found at ${LLAMA_DIR}. Building without native inference.")
endif()
