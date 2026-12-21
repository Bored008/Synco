cmake_minimum_required(VERSION 3.22.1)
project(synco_audio LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

option(SYNCO_REQUIRE_OPUS "Fail configuration if libopus is not found" OFF)
option(SYNCO_FETCH_OPUS "Fetch and build libopus v1.5.2 when not preinstalled" ON)

find_package(oboe REQUIRED CONFIG)
find_library(log-lib log)

find_package(Opus QUIET)
if(NOT Opus_FOUND)
    find_package(PkgConfig QUIET)
    if(PkgConfig_FOUND)
        pkg_check_modules(OPUS QUIET opus)
    endif()
endif()

if(NOT Opus_FOUND AND NOT OPUS_FOUND AND SYNCO_FETCH_OPUS)
    include(FetchContent)
    set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
    set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
    set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
    set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
    set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
    set(OPUS_ENABLE_FLOAT_API ON CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

    FetchContent_Declare(
        opus
        GIT_REPOSITORY https://github.com/xiph/opus.git
        GIT_TAG v1.5.2
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(opus)
    if(TARGET opus)
        set(SYNCO_FETCHED_OPUS ON)
    endif()
endif()

add_library(synco_audio SHARED
    oboe_player.cpp
    opus_codec.cpp
    jni_bridge.cpp
)

target_include_directories(synco_audio PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_link_libraries(synco_audio
    oboe::oboe
    ${log-lib}
)

if(Opus_FOUND)
    target_compile_definitions(synco_audio PRIVATE SYNCO_HAS_OPUS=1)
    if(TARGET Opus::opus)
        target_link_libraries(synco_audio Opus::opus)
    else()
        target_include_directories(synco_audio PRIVATE ${OPUS_INCLUDE_DIRS})
        target_link_libraries(synco_audio ${OPUS_LIBRARIES})
    endif()
elseif(OPUS_FOUND)
    target_compile_definitions(synco_audio PRIVATE SYNCO_HAS_OPUS=1)
    target_include_directories(synco_audio PRIVATE ${OPUS_INCLUDE_DIRS})
    target_link_libraries(synco_audio ${OPUS_LINK_LIBRARIES})
elseif(SYNCO_FETCHED_OPUS)
    target_compile_definitions(synco_audio PRIVATE SYNCO_HAS_OPUS=1)
    target_include_directories(synco_audio PRIVATE ${opus_SOURCE_DIR}/include)
    target_link_libraries(synco_audio opus)
elseif(SYNCO_REQUIRE_OPUS)
    message(FATAL_ERROR "libopus is required (SYNCO_REQUIRE_OPUS=ON) but was not found")
else()
    message(WARNING "libopus not found; building synco_audio without Opus codec (isUsingOpus() == false)")
endif()
