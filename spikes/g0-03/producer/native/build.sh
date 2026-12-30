#!/usr/bin/env bash
set -euo pipefail
source_dir="$(cd "$(dirname "$0")" && pwd)"
mode="$1"
output="$2"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
export CARGO_TARGET_DIR="$work/target"
build_target() {
  cargo build --manifest-path "$source_dir/Cargo.toml" --locked --offline --release --target "$1"
}
mkdir -p "$output"
case "$mode" in
  desktop)
    : "${JAVA_HOME:?JAVA_HOME must point to pinned JDK}"
    test "$(uname -m)" = arm64
    build_target aarch64-apple-darwin
    mkdir -p "$output/native/macos-arm64"
    clang -arch arm64 -dynamiclib -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
      "$source_dir/jni.c" "$CARGO_TARGET_DIR/aarch64-apple-darwin/release/libg0stub.a" \
      -o "$output/native/macos-arm64/libg0stub.dylib"
    ;;
  cinterop)
    test "$(uname -m)" = arm64
    build_target aarch64-apple-darwin
    cp "$CARGO_TARGET_DIR/aarch64-apple-darwin/release/libg0stub.a" "$output/"
    cp "$source_dir/g0stub.h" "$output/"
    cat > "$3" <<DEF
headers = g0stub.h
package = g0stub
compilerOpts = -I$output
staticLibraries = libg0stub.a
libraryPaths = $output
DEF
    ;;
  android)
    : "${ANDROID_NDK_HOME:?ANDROID_NDK_HOME must be pinned}"
    ndk="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
    for abi in arm64-v8a x86_64; do
      case "$abi" in
        arm64-v8a) rust=aarch64-linux-android; clangname=aarch64-linux-android23-clang; export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$ndk/$clangname" ;;
        x86_64) rust=x86_64-linux-android; clangname=x86_64-linux-android23-clang; export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$ndk/$clangname" ;;
      esac
      build_target "$rust"
      mkdir -p "$output/jni/$abi"
      "$ndk/$clangname" -shared -fPIC "$source_dir/jni.c" \
        "$CARGO_TARGET_DIR/$rust/release/libg0stub.a" -Wl,-z,max-page-size=16384 \
        -Wl,-z,common-page-size=16384 -ldl -llog -lm -o "$output/jni/$abi/libg0stub.so"
    done
    ;;
  wasm)
    build_target wasm32-unknown-unknown
    mkdir -p "$output/g0worker"
    cp "$CARGO_TARGET_DIR/wasm32-unknown-unknown/release/g0stub.wasm" "$output/g0worker/"
    cp "$source_dir/worker.js" "$output/g0worker/"
    ;;
  *) echo "Unknown build mode: $mode" >&2; exit 2 ;;
esac
