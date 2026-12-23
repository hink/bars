#!/bin/sh
# Builds the Android app: the Rust core (crates/bars-android) for 64-bit ARM,
# then the APK. Rust is always built optimized: speech is far too slow
# otherwise.
#
# Needs the Android SDK with an NDK (ANDROID_HOME, default ~/Android/Sdk),
# cargo-ndk (cargo install cargo-ndk), the aarch64-linux-android Rust target
# and a JDK 17 or newer.
#
# usage: scripts/build-android.sh [debug|release]
#        → android/app/build/outputs/apk/<debug|release>/app-<…>.apk
set -eu
cd "$(dirname "$(readlink -f "$0")")/.."
variant=${1:-debug}
case "$variant" in
    debug) task=assembleDebug ;;
    release) task=assembleRelease ;;
    *) echo "usage: $0 [debug|release]" >&2; exit 2 ;;
esac

: "${ANDROID_HOME:=$HOME/Android/Sdk}"
export ANDROID_HOME
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    ANDROID_NDK_HOME=$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -n 1)
    export ANDROID_NDK_HOME
fi

# Polish (llama.cpp) is several times slower without the dot-product
# instructions, which phones have had since about 2018. Bars checks for them
# before it uses polish (polish::supported), so older ones only go without it.
export GGML_CPU_ARM_ARCH=armv8.2-a+dotprod

cargo ndk -t arm64-v8a -P 29 -o android/app/src/main/jniLibs --link-libcxx-shared \
    build -p bars-android --release

cd android
./gradlew --console=plain "$task"
