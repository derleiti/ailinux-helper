cmake_minimum_required(VERSION 3.22)
project(nova-whisper C CXX)

if(NOT DEFINED NOVA_WHISPER_DIR)
    message(FATAL_ERROR "Pass -DNOVA_WHISPER_DIR=/path/to/whisper.cpp (pinned checkout)")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
add_subdirectory(${NOVA_WHISPER_DIR} whisper-build)

add_library(nova-whisper SHARED nova_whisper_jni.cpp)
target_compile_features(nova-whisper PRIVATE cxx_std_17)
target_compile_options(nova-whisper PRIVATE -O3)
target_link_libraries(nova-whisper PRIVATE whisper log)
