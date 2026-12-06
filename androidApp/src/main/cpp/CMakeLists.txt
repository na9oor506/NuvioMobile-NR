cmake_minimum_required(VERSION 3.22.1)
project(nuvio_byedpi LANGUAGES C)

file(GLOB NUVIO_BYEDPI_SRC "${CMAKE_CURRENT_LIST_DIR}/byedpi/*.c")
add_library(
    nuvio_byedpi
    SHARED
    ${NUVIO_BYEDPI_SRC}
    byedpi_jni.c
)
target_include_directories(nuvio_byedpi PRIVATE "${CMAKE_CURRENT_LIST_DIR}/byedpi")
target_compile_options(nuvio_byedpi PRIVATE -std=c99 -O2 -Wall -Wno-unused -Wno-unused-parameter)
target_compile_definitions(nuvio_byedpi PRIVATE ANDROID_APP)
find_library(log-lib log)
target_link_libraries(nuvio_byedpi android ${log-lib} dl)
target_link_options(nuvio_byedpi PRIVATE "-Wl,--wrap=daemon" "-Wl,-z,max-page-size=16384")
