#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
source scripts/env_ssd.sh

if (( $# > 1 )) || [[ $# -eq 1 && $1 != --with-x86_64 ]]; then
    printf 'Usage: %s [--with-x86_64]\n' "$0" >&2
    exit 2
fi

build_target() {
    local target=$1 abi=$2
    cargo build --manifest-path rust/Cargo.toml -p vlog-ffi --release --target "$target"
    install -Dm755 "${CARGO_TARGET_DIR}/${target}/release/libvlog_core.so" \
        "app/src/main/jniLibs/${abi}/libvlog_core.so"
}

build_target aarch64-linux-android arm64-v8a
build_target x86_64-linux-android x86_64

for abi in arm64-v8a x86_64; do
    library="app/src/main/jniLibs/${abi}/libvlog_core.so"
    if [[ ! -s "$library" ]]; then
        printf 'Missing or empty Android native library: %s\n' "$library" >&2
        exit 1
    fi
done
