#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
case "${1:-arm64-v8a}" in
  arm64-v8a) target=aarch64-linux-android ;;
  armeabi-v7a) target=armv7-linux-androideabi ;;
  x86_64) target=x86_64-linux-android ;;
  *) echo 'Expected armeabi-v7a, arm64-v8a or x86_64' >&2; exit 1 ;;
esac
# The NDK uses armv7a for the same ABI Rust names armv7.
clang_target=${target/armv7-/armv7a-}
abi=${1:-arm64-v8a}
toolchain="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64"
triple=${target//-/_}
upper=${triple^^}
export "CC_$triple=$toolchain/bin/${clang_target}26-clang"
export "AR_$triple=$toolchain/bin/llvm-ar"
export "CARGO_TARGET_${upper}_LINKER=$toolchain/bin/${clang_target}26-clang"
export "CARGO_TARGET_${upper}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
export "BINDGEN_EXTRA_CLANG_ARGS_$triple=--sysroot=$toolchain/sysroot --target=${clang_target}26"
cargo build --manifest-path ../core/Cargo.toml --target "$target" --locked --release
dest="app/build/native/$abi"
mkdir -p "$dest"
cp "../core/target/$target/release/libvynl.so" "$dest/"
"$toolchain/bin/llvm-readelf" --dyn-syms --wide "$dest/libvynl.so" | grep 'Java_app_vynl_Core_run'
du -h "$dest/libvynl.so"
