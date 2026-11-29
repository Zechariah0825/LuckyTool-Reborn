cmake_minimum_required(VERSION 3.22.1)

project(colorx_loader_shim LANGUAGES CXX)

add_library(colorx-loader SHARED
    colorx_loader_shim.cpp
)

set_target_properties(colorx-loader PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)

target_compile_options(colorx-loader PRIVATE
    -Wall
    -Wextra
    -Werror
    -fno-exceptions
    -fno-rtti
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
)

target_link_options(colorx-loader PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
)

target_link_libraries(colorx-loader PRIVATE
    dl
    log
)
