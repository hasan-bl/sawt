cmake_minimum_required(VERSION 3.18)
project(sawtwhisper C CXX)

set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

add_subdirectory(whisper.cpp)

add_library(sawtwhisper SHARED whisper_jni.cpp)
target_link_libraries(sawtwhisper whisper log)
target_compile_options(sawtwhisper PRIVATE -O2)
