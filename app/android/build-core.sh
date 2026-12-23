#!/usr/bin/env bash
# Builds the Rust core for Android and generates its Kotlin bindings.
# Usage: build-core.sh <jniLibs out dir> <kotlin out dir> [debug|release] [CAS jniLibs out dir] [Typeset jniLibs out dir]
#
# The core (libnb_ffi.so) never contains the CAS. With the fourth argument, the CAS library
# (libkahie_cas.so, crate nb-cas) is built into that directory for the optional module
# "Maths tools" (app/android/cas); it includes Giac when KAHIE_FEATURES contains "giac".
set -euo pipefail
JNI_OUT=$1
KT_OUT=$2
PROFILE=${3:-release}
CAS_OUT=${4:-}
TYPESET_OUT=${5:-}
export PATH="$HOME/.cargo/bin:$PATH"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  ANDROID_NDK_HOME=$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)
  export ANDROID_NDK_HOME
fi
cd "$(dirname "$0")/../../core"
FLAG=$([[ $PROFILE == release ]] && echo --release || true)
TARGETS=(-t arm64-v8a -t x86_64)
echo "build-core: features: ${KAHIE_FEATURES:-none}"
cargo ndk "${TARGETS[@]}" --platform 31 -o "$JNI_OUT" build $FLAG -p nb-ffi
if [[ -n "$CAS_OUT" ]]; then
  CAS_FEATURES=()
  if [[ ",${KAHIE_FEATURES:-}," == *,giac,* ]]; then CAS_FEATURES=(--features giac); fi
  cargo ndk "${TARGETS[@]}" --platform 31 -o "$CAS_OUT" build $FLAG -p nb-cas "${CAS_FEATURES[@]}"
  # cargo ndk copies every .so the package produced: keep only the CAS library itself.
  find "$CAS_OUT" -name '*.so' ! -name libkahie_cas.so -delete
fi
if [[ -n "$TYPESET_OUT" ]]; then
  # The Typst library (typeset/, its own workspace) for the optional module "Typeset PDF" (app/android/typeset).
  (cd ../typeset && cargo ndk "${TARGETS[@]}" --platform 31 -o "$TYPESET_OUT" build $FLAG)
  find "$TYPESET_OUT" -name '*.so' ! -name libkahie_typeset.so -delete
fi
# Debug information and the static symbol table are not needed on the phone (about a third of
# the core's size). The dynamic symbols stay: JNA finds the core's functions through them.
STRIP=$(ls "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip 2>/dev/null | head -1 || true)
if [[ $PROFILE == release && -n "$STRIP" ]]; then
  find "$JNI_OUT" ${CAS_OUT:+"$CAS_OUT"} ${TYPESET_OUT:+"$TYPESET_OUT"} -name '*.so' -exec "$STRIP" --strip-unneeded {} +
  echo "build-core: stripped with $STRIP"
fi
find "$JNI_OUT" ${CAS_OUT:+"$CAS_OUT"} ${TYPESET_OUT:+"$TYPESET_OUT"} -name '*.so' -exec ls -l {} +
# Bindings are generated from a host build of the same crate (UniFFI library mode).
cargo build $FLAG -p nb-ffi
rm -rf "$KT_OUT"
cargo run -q $FLAG -p nb-ffi --bin uniffi-bindgen -- generate \
  --library "target/$PROFILE/libnb_ffi.so" --language kotlin --no-format --out-dir "$KT_OUT"
