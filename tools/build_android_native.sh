#!/usr/bin/env bash
# Research-only cross build; no Gradle or APK mutation.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 28.0.13004108}"
ndk=$(cd "$ANDROID_NDK_HOME" && pwd)
version=28.0.13004108
rust=1.85.1
api=34
actual=$(awk -F= '$1 ~ /^[[:space:]]*Pkg[.]Revision[[:space:]]*$/ {v=$2; sub(/^[[:space:]]+/,"",v); sub(/[[:space:]]+$/,"",v); print v}' "$ndk/source.properties")
if [[ "$actual" != "$version" ]]; then
  printf 'Wrong NDK version: expected %s, observed <%s>\n' "$version" "$actual" >&2; exit 1
fi
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
root="$PWD/out/android-native-reference"
mkdir -p "$root"
rustup run "$rust" rustc --version
for spec in 'arm64-v8a:aarch64-linux-android:aarch64-linux-android' 'armeabi-v7a:armv7-linux-androideabi:armv7a-linux-androideabi' 'x86_64:x86_64-linux-android:x86_64-linux-android' 'x86:i686-linux-android:i686-linux-android'; do
  IFS=: read -r abi target clang_target <<< "$spec"
  cc="$tools/$clang_target$api-clang"
  key="CARGO_TARGET_$(printf '%s' "$target" | tr '[:lower:]-' '[:upper:]_')_LINKER"
  mkdir -p "$root/$abi"
  env "$key=$cc" RUSTFLAGS='-C relocation-model=pic' cargo +"$rust" build \
    --manifest-path native/motion-ffi/Cargo.toml --target-dir "$PWD/native/motion-ffi/target" \
    --target "$target" --release --locked --offline
  "$cc" -std=c11 -Wall -Wextra -Werror -fPIC -shared \
    -Wl,--no-undefined -Wl,--exclude-libs,ALL -Wl,--version-script=native/motion-ffi/jni.exports \
    -Wl,-soname,libmotionfg_motion_jni.so -Wl,-z,max-page-size=16384 \
    native/motion-ffi/motion_jni.c "native/motion-ffi/target/$target/release/libmotionfg_motion_ffi.a" \
    -ldl -llog -lm -latomic -o "$root/$abi/libmotionfg_motion_jni.so"
  "$tools/llvm-strip" --strip-unneeded "$root/$abi/libmotionfg_motion_jni.so"
done
python3 tools/verify_android_native.py --self-test --root "$root" --tools "$tools"
