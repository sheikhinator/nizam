cmake_minimum_required(VERSION 3.22.1)
project(orbit C CXX)
set(CMAKE_CXX_STANDARD 17)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../core ${CMAKE_BINARY_DIR}/core)
add_library(orbit SHARED jni.cpp)
target_include_directories(orbit PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../core)
target_compile_options(orbit PRIVATE -O2)
target_link_libraries(orbit orbitcore log)

# The game player: our own small frontend that runs PPSSPP's core (libppsspp_core.so, built from
# PPSSPP's own sources by the build machine) and gives it a screen, sound and buttons.
add_library(orbitplay SHARED play/android_play.cpp play/runner.cpp play/vfs.cpp)
target_compile_options(orbitplay PRIVATE -O2 -Wall)
target_link_libraries(orbitplay EGL GLESv3 aaudio android log dl)

# Remaster: AI texture upscaling on the phone with ncnn (BSD-3-Clause). The build machine
# puts ncnn's Android package in third_party/ncnn-android-vulkan before building.
set(ORBIT_NCNN ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/ncnn-android-vulkan/${ANDROID_ABI}/lib/cmake/ncnn)
if(EXISTS ${ORBIT_NCNN}/ncnnConfig.cmake)
    set(ncnn_DIR ${ORBIT_NCNN})
    find_package(ncnn REQUIRED)
    add_library(orbitai SHARED remaster/upscale.cpp)
    target_compile_options(orbitai PRIVATE -O2 -Wall)
    target_link_libraries(orbitai ncnn android log)
else()
    message(WARNING "ncnn not found: Remaster's AI upscaling is left out of this build")
endif()
