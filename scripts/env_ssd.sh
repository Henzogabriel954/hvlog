#!/usr/bin/env bash
# Shared environment pinning all builds, caches, and temp files to /mnt/dados SSD.

export CARGO_HOME="/mnt/dados/home/henzogabriel954/.cargo"
export CARGO_TARGET_DIR="/mnt/dados/home/henzogabriel954/.cache/team-vlog-build/cargo-target"
export RUSTUP_HOME="/home/henzogabriel954/.rustup"

export GRADLE_USER_HOME="/mnt/dados/home/henzogabriel954/.gradle"
export JAVA_HOME="/home/henzogabriel954/Android/jdk17"
export ANDROID_HOME="/home/henzogabriel954/Android/Sdk"
export ANDROID_SDK_ROOT="/home/henzogabriel954/Android/Sdk"
export ANDROID_NDK_HOME="/home/henzogabriel954/Android/Sdk/ndk/28.2.13676358"
export TMPDIR="/mnt/dados/home/henzogabriel954/.cache/team-vlog-build/tmp"

NDK_BIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC_aarch64_linux_android="${NDK_BIN}/aarch64-linux-android26-clang"
export CXX_aarch64_linux_android="${NDK_BIN}/aarch64-linux-android26-clang++"
export AR_aarch64_linux_android="${NDK_BIN}/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="${NDK_BIN}/aarch64-linux-android26-clang"

export CC_x86_64_linux_android="${NDK_BIN}/x86_64-linux-android26-clang"
export CXX_x86_64_linux_android="${NDK_BIN}/x86_64-linux-android26-clang++"
export AR_x86_64_linux_android="${NDK_BIN}/llvm-ar"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="${NDK_BIN}/x86_64-linux-android26-clang"

export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"

mkdir -p "${CARGO_HOME}" "${CARGO_TARGET_DIR}" "${GRADLE_USER_HOME}" "${TMPDIR}"
