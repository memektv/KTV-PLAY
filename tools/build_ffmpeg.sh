#!/bin/bash
# How I build the static FFmpeg libraries in app/src/main/cpp/ffmpeg/<ABI>/ (Windows, Git Bash, Android NDK 28.2).
# Source: FFmpeg n7.1.1 (https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz) unpacked to C:/kamff/ffmpeg.
# Only the H.264, HEVC and MPEG-2 video decoders; no --enable-gpl, so the result is LGPL 2.1 or later.
# Usage: ./build_ffmpeg.sh arm64-v8a   (also armeabi-v7a, x86, x86_64); output in C:/kamff/out/<ABI>.
export TMPDIR=/c/kamff/tmp TMP=/c/kamff/tmp TEMP=/c/kamff/tmp
set -e
ABI=$1
NDK="$(cygpath -m "$LOCALAPPDATA")/Android/Sdk/ndk/28.2.13676358"
TC="$NDK/toolchains/llvm/prebuilt/windows-x86_64"
SYS="$TC/sysroot"
MAKE="$NDK/prebuilt/windows-x86_64/bin/make.exe"
case $ABI in
  arm64-v8a)   T=aarch64-linux-android24; ARCH=aarch64; CPU=armv8-a; EXTRA="--enable-neon" ;;
  armeabi-v7a) T=armv7a-linux-androideabi24; ARCH=arm; CPU=armv7-a; EXTRA="--enable-neon --enable-thumb" ;;
  x86)         T=i686-linux-android24; ARCH=x86; CPU=i686; EXTRA="--disable-x86asm --disable-asm" ;;
  x86_64)      T=x86_64-linux-android24; ARCH=x86_64; CPU=x86-64; EXTRA="--disable-x86asm" ;;
esac
B=/c/kamff/build/$ABI; P=/c/kamff/out/$ABI
rm -rf $B; mkdir -p $B; cd $B
C:/kamff/ffmpeg/configure --prefix=$(cygpath -m $P) --target-os=android --arch=$ARCH --cpu=$CPU --enable-cross-compile \
  --cc="$TC/bin/clang.exe" --cxx="$TC/bin/clang++.exe" --ar="$TC/bin/llvm-ar.exe" --nm="$TC/bin/llvm-nm.exe" \
  --ranlib="$TC/bin/llvm-ranlib.exe" --strip="$TC/bin/llvm-strip.exe" --host-cc="$TC/bin/clang.exe" \
  --host-cflags="--target=$T --sysroot=$SYS" --host-ldflags="--target=$T --sysroot=$SYS" \
  --extra-cflags="--target=$T --sysroot=$SYS -O3 -fPIC" --extra-ldflags="--target=$T --sysroot=$SYS" \
  --enable-pic --enable-static --disable-shared --disable-programs --disable-doc --disable-network \
  --disable-autodetect --disable-everything --disable-avformat --disable-swscale --disable-swresample \
  --disable-avfilter --disable-avdevice --disable-hwaccels --disable-debug \
  --enable-avcodec --enable-decoder=h264,hevc,mpeg2video --enable-parser=h264,hevc,mpegvideo $EXTRA > configure.log 2>&1 || { tail -30 configure.log; tail -40 ffbuild/config.log; exit 1; }
sed -i 's#/c/kamff/#C:/kamff/#g' Makefile ffbuild/config.mak
"$MAKE" -j8 > make.log 2>&1 || { tail -30 make.log; exit 1; }
"$MAKE" install > /dev/null
ls -la $P/lib
