#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
case "${1:-simulator}" in
  simulator) target=aarch64-apple-ios-sim; sdk=iphonesimulator ;;
  device) target=aarch64-apple-ios; sdk=iphoneos ;;
  *) exit 2 ;;
esac
export BINDGEN_EXTRA_CLANG_ARGS="-isysroot $(xcrun --sdk "$sdk" --show-sdk-path)"
export IPHONEOS_DEPLOYMENT_TARGET=16.0
cargo build --locked --manifest-path ../core/Cargo.toml --target "$target" --release
xcodegen generate
