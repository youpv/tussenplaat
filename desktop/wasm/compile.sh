#!/bin/sh
# Use Clang/wasm-ld and header-only libc++ from the same NDK as Android.
# No Android objects or system libraries are linked into the browser module.
set -eu
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_NDK_HOME}/ndk/27.1.12297006}
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
inc="$llvm/sysroot/usr/include"
# Select the 32-bit bionic declarations in sys/user.h. wasm32 supplies the
# actual calling convention, integer widths, memory instructions and linker.
exec "$llvm/bin/clang++" --target=wasm32-unknown-unknown -nostdlib -nostdinc++ \
  -isystem "$inc/c++/v1" -isystem "$inc/i686-linux-android" -isystem "$inc" \
  -D__i386__ -DNDEBUG -D_LIBCPP_HAS_NO_THREADS -D_LIBCPP_HAS_NO_LOCALIZATION \
  -D_LIBCPP_HAS_NO_FILESYSTEM -D_LIBCPP_HAS_NO_WIDE_CHARACTERS -fno-exceptions \
  -fno-rtti -O2 -std=c++20 -mbulk-memory -Icore/src "$@"
