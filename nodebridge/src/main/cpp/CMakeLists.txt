cmake_minimum_required(VERSION 3.22.1)
project(musichub_nodebridge CXX)

# LIBNODE_DIR is passed by Gradle (see :nodebridge:fetchLibnode). arm64-v8a only.
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "nodebridge supports arm64-v8a only (got ${ANDROID_ABI})")
endif()

add_library(node SHARED IMPORTED)
set_target_properties(node PROPERTIES
    IMPORTED_LOCATION ${LIBNODE_DIR}/jniLibs/${ANDROID_ABI}/libnode.so)

add_library(musichub_nodebridge SHARED nodebridge.cpp)
set_target_properties(musichub_nodebridge PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
target_compile_options(musichub_nodebridge PRIVATE -fvisibility=hidden -Wall -Wextra)
target_include_directories(musichub_nodebridge PRIVATE ${LIBNODE_DIR}/include/node)
target_link_libraries(musichub_nodebridge node log)

# Share libc++_shared with libnode (see build.gradle.kts); 16 KB page alignment for our own lib.
target_link_options(musichub_nodebridge PRIVATE -Wl,-z,max-page-size=16384)
