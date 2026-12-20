cmake_minimum_required(VERSION 3.22.1)
project("s4crypto" C CXX)

# Compiled-in paths (debug info, __FILE__) would tie the library to where the
# checkout, its build directory and the SDK are installed, so the same commit
# would give different bytes on another machine. Map each to a fixed name.
add_compile_options(-ffile-prefix-map=${CMAKE_SOURCE_DIR}=.)
# The compilation directory is the build directory as the compiler sees it, which
# may differ from CMAKE_BINARY_DIR by a symlink, so record it as "." instead.
add_compile_options(-fdebug-compilation-dir=.)
if(CMAKE_ANDROID_NDK)
    add_compile_options(-ffile-prefix-map=${CMAKE_ANDROID_NDK}=/ndk)
endif()

# Vendored bc-shamir + the bc-crypto-base subset it needs (SHA-256/512,
# HMAC-SHA256, PBKDF2-HMAC-SHA256/SHA512, memzero). No external linkage; this is
# a self-contained static library used by the SLIP-39 JNI facade.
add_library(shamir STATIC
    bc-shamir/shamir.c
    bc-shamir/hazmat.c
    bc-shamir/interpolate.c
    bc-crypto-base/sha2.c
    bc-crypto-base/hmac.c
    bc-crypto-base/memzero.c
    bc-crypto-base/pbkdf2.c
)

target_include_directories(shamir PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/bc-crypto-base
)

set_target_properties(shamir PROPERTIES
    C_STANDARD 99
    C_STANDARD_REQUIRED YES
)

# Vendored bc-slip39 (single-group scheme; see bc-slip39/PIN.txt for the pinned
# commit). Its sources include <bc-shamir/bc-shamir.h> and
# <bc-crypto-base/bc-crypto-base.h>, so the cpp root is on the include path.
add_library(slip39 STATIC
    bc-slip39/encoding.c
    bc-slip39/encrypt.c
    bc-slip39/mnemonics.c
    bc-slip39/rs1024.c
    bc-slip39/util.c
)

target_include_directories(slip39 PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/bc-slip39
)

set_target_properties(slip39 PROPERTIES
    C_STANDARD 99
    C_STANDARD_REQUIRED YES
)

target_link_libraries(slip39 shamir)

# JNI facade. Built for arm64-v8a, armeabi-v7a, and x86_64
# (see app/build.gradle.kts abiFilters).
add_library(slip39_jni SHARED
    slip39_jni.cpp
)

target_include_directories(slip39_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/bc-slip39
    ${CMAKE_CURRENT_SOURCE_DIR}/bc-crypto-base
)

target_link_libraries(slip39_jni slip39 shamir)
