#!/usr/bin/env bash
# Builds the speech library (sherpa-onnx) from source for the F-Droid flavor, into
# gearslip/src/fdroid/jniLibs. Run it before assembleFdroidRelease. The GitHub flavor uses the
# prebuilt libraries in gearslip/src/github/jniLibs instead.
#
# F-Droid publishes our APK only if its own build matches ours byte for byte, so nothing about the
# computer may end up in the output: no folder names, dates, build ids or compiler stamps.
#
# It needs git, curl, unzip, cmake, and the NDK named by ndkVersion in gearslip/build.gradle.kts.
# Settings, all optional:
#   ANDROID_NDK     the NDK folder (default: the right one under ANDROID_HOME)
#   SHERPA_ONNX_SRC a sherpa-onnx checkout to use rather than fetching one
#   CMAKE           the cmake to run
#   JOBS            how many files to compile at once (default: one per processor)
set -euo pipefail

# v1.13.8, the version of the Kotlin files in com/k2fsa/sherpa/onnx. Change them together.
sherpa_commit=11afbd009a7f8c08f4bcf2fc1b265d0df4670fbf
# Of the onnxruntime-android AAR at the version in gradle/libs.versions.toml.
onnxruntime_sha256=f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9
abis=(arm64-v8a armeabi-v7a x86_64)

root=$(cd "$(dirname "$0")/.." && pwd)
work=$root/build/sherpa-onnx
out=$root/gearslip/src/fdroid/jniLibs
cmake=${CMAKE:-cmake}

die() { echo "build-sherpa: $*" >&2; exit 1; }

ndk_version=$(sed -nE 's/^ *ndkVersion = "(.*)"/\1/p' "$root/gearslip/build.gradle.kts")
min_sdk=$(sed -nE 's/^ *minSdk = ([0-9]+)/\1/p' "$root/gearslip/build.gradle.kts")
onnxruntime_version=$(sed -nE 's/^onnxruntime = "(.*)"/\1/p' "$root/gradle/libs.versions.toml")
[ -n "$ndk_version" ] && [ -n "$min_sdk" ] && [ -n "$onnxruntime_version" ] ||
  die "couldn't read the versions from the Gradle files"

ndk=${ANDROID_NDK:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/$ndk_version}
grep -qs "^Pkg.Revision = $ndk_version\$" "$ndk/source.properties" ||
  die "NDK $ndk_version isn't in $ndk"

rm -rf "$work" "$out"
mkdir -p "$work" "$out"

src=${SHERPA_ONNX_SRC:-$work/src}
if [ -z "${SHERPA_ONNX_SRC:-}" ]; then
  git init -q "$src"
  git -C "$src" fetch -q --depth 1 https://github.com/k2-fsa/sherpa-onnx.git "$sherpa_commit"
  git -C "$src" checkout -q FETCH_HEAD
fi
src=$(cd "$src" && pwd)
[ "$(git -C "$src" rev-parse HEAD)" = "$sherpa_commit" ] || die "$src isn't at $sherpa_commit"

# Microsoft's ONNX Runtime from Maven Central, for its headers and to link against. Gradle packs
# the same version into the APK.
aar=onnxruntime-android-$onnxruntime_version.aar
curl -sSfL --retry 3 -o "$work/$aar" \
  "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/$onnxruntime_version/$aar"
echo "$onnxruntime_sha256  $work/$aar" | sha256sum -c --quiet -
unzip -q "$work/$aar" 'headers/*' 'jni/*' -d "$work/onnxruntime"

# Log messages hold source paths; make them relative.
flags="-ffile-prefix-map=$src=. -ffile-prefix-map=$work=. -ffile-prefix-map=$ndk=ndk"

# Sherpa-onnx turns on link-time optimization if cmake says it works, and cmake's versions disagree.
# Cmake finds this module before its own, so the answer is always no.
mkdir "$work/cmake"
cat > "$work/cmake/CheckIPOSupported.cmake" <<'EOF'
macro(check_ipo_supported result_word result)
  set(${result} FALSE)
endmacro()
EOF

for abi in "${abis[@]}"; do
  export SHERPA_ONNXRUNTIME_INCLUDE_DIR=$work/onnxruntime/headers
  export SHERPA_ONNXRUNTIME_LIB_DIR=$work/onnxruntime/jni/$abi
  # Without Git, sherpa-onnx leaves its commit and date blank. The date is in local time.
  "$cmake" -S "$src" -B "$work/$abi" -G "Unix Makefiles" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" \
    -DANDROID_PLATFORM="android-$min_sdk" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_MODULE_PATH="$work/cmake" \
    -DCMAKE_C_FLAGS="$flags" \
    -DCMAKE_CXX_FLAGS="$flags" \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--build-id=none" \
    -DCMAKE_DISABLE_FIND_PACKAGE_Git=ON \
    -DBUILD_SHARED_LIBS=ON \
    -DSHERPA_ONNX_ENABLE_JNI=ON \
    -DSHERPA_ONNX_ENABLE_C_API=OFF \
    -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF \
    -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF \
    -DSHERPA_ONNX_ENABLE_TTS=OFF \
    -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF
  "$cmake" --build "$work/$abi" --target sherpa-onnx-jni --parallel "${JOBS:-$(nproc)}"
  mkdir -p "$out/$abi"
  "$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-all \
    -o "$out/$abi/libsherpa-onnx-jni.so" \
    "$(find "$work/$abi" -name libsherpa-onnx-jni.so -print -quit)"
done

(cd "$out" && sha256sum */*.so)
