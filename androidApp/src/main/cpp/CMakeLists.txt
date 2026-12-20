cmake_minimum_required(VERSION 3.22.1)
project(synco_audio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)
find_library(log-lib log)

add_library(synco_audio SHARED
    oboe_player.cpp
    jni_bridge.cpp
)

target_include_directories(synco_audio PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_link_libraries(synco_audio
    oboe::oboe
    ${log-lib}
)
