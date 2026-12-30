cmake_minimum_required(VERSION 3.22)
project(characterchat LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
foreach(part COMMON TOOLS EXAMPLES TESTS SERVER APP)
    set(LLAMA_BUILD_${part} OFF CACHE BOOL "" FORCE)
endforeach()
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Needs a phone from about 2021 or later. NativeEngine.kt checks for these before it uses them.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16+i8mm" CACHE STRING "" FORCE)
endif()

# Keeps the folder paths of the computer that builds this out of the app.
get_filename_component(ROOT ${CMAKE_CURRENT_LIST_DIR}/../../../.. ABSOLUTE)
add_compile_options(-ffile-prefix-map=${ROOT}=.)

add_subdirectory(${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp llama EXCLUDE_FROM_ALL)
add_library(characterchat SHARED engine.cpp bridge.cpp memory.cpp)
target_link_options(characterchat PRIVATE -Wl,--wrap=ggml_aligned_malloc,--wrap=ggml_aligned_free)
target_link_libraries(characterchat PRIVATE llama)
