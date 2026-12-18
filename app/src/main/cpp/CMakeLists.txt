cmake_minimum_required(VERSION 3.22.1)
project(kamvideo C)

set(FF ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI})

add_library(avcodec STATIC IMPORTED)
set_target_properties(avcodec PROPERTIES IMPORTED_LOCATION ${FF}/lib/libavcodec.a)
add_library(avutil STATIC IMPORTED)
set_target_properties(avutil PROPERTIES IMPORTED_LOCATION ${FF}/lib/libavutil.a)

add_library(kamvideo SHARED kamvideo.c)
target_include_directories(kamvideo PRIVATE ${FF}/include)
target_compile_options(kamvideo PRIVATE -O3)
# Keep FFmpeg's symbols private so they never clash with the audio FFmpeg library.
target_link_options(kamvideo PRIVATE -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
target_link_libraries(kamvideo avcodec avutil android log m z)
