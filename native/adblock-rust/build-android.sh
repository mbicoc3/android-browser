#!/usr/bin/env bash
set -euo pipefail

# Optional script to compile Brave's adblock-rust JNI bridge into app/src/main/jniLibs/
# Requires: rustup + Android targets, cargo-ndk, and Android NDK.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/../.." && pwd)"
OUT_JNI_DIR="${ROOT_DIR}/app/src/main/jniLibs"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "cargo-ndk is required (install via: cargo install cargo-ndk)" >&2
  exit 1
fi

if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "${ANDROID_SDK_ROOT}/ndk" ]; then
  LATEST_NDK="$(ls -1d "${ANDROID_SDK_ROOT}/ndk/"* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$LATEST_NDK" ]; then
    export ANDROID_NDK_HOME="$LATEST_NDK"
  fi
fi

mkdir -p "$OUT_JNI_DIR"
cd "$SCRIPT_DIR"

cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -t x86_64 \
  -o "$OUT_JNI_DIR" \
  build --release

echo "Built liborbit_adblock_rust.so into $OUT_JNI_DIR"
