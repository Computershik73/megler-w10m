#!/bin/bash
# PDFium, Android's own reader of PDF files, as a library of Megler's Android: build/pdfium/libmegler_pdf.so (armeabi-v7a), which
# android.graphics.pdf.PdfRenderer draws pages with where the phone's shell has nothing of the kind for it (megler.Pdfium; Windows has:
# app/Megler/player/PdfHost.cpp). It goes into the Android root as /system/lib/libmegler_pdf.so and is loaded when an app opens its first file.
#
#   tools/build-pdfium.sh            (from Git Bash; needs git, and an Android NDK: MEGLER_NDK, else ~/Documents/android-ndk-r21e)
#
# The sources are fetched once into build/pdfium, each at one tag of Android's (android-14.0.0_r1), and are not kept in this repository:
#
#   src             external/pdfium: PDFium of 2019 with the fixes Android 14 has for it. What Android builds of it, but for
#                   its forms' JavaScript, XFA and the pictures XFA alone has. (BSD; LICENSE and those of its third_party.)
#   freetype        external/freetype: its fonts' outlines (FTL)
#   libjpeg-turbo   external/libjpeg-turbo: its JPEG pictures, by NEON (IJG, BSD, zlib)
#
# tools/pdfium has what is Megler's: megler_pdf.cpp, the natives of megler.Pdfium; and in include/ two stand-ins that are found first, malloc for
# Chromium's PartitionAlloc and the few questions about characters that ICU was asked.
#
# How it is compiled and linked follows tools/android9-natives.sh, where the reasons are: lld, plain relocations, both hash tables, libc++ inside and
# hidden, no import that nothing has.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# (The compiler reads its flags from files, where Git Bash puts no path into Windows' form.)
if command -v cygpath > /dev/null; then ROOT="$(cygpath -m "$ROOT")"; fi
OUT="$ROOT/build/pdfium"
TAG=android-14.0.0_r1
NDK="${MEGLER_NDK:-${USERPROFILE:-$HOME}/Documents/android-ndk-r21e}"
NDK="${NDK//\\//}"
BIN=$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin 2> /dev/null | head -1 || true)
[ -n "$BIN" ] || { echo "no Android NDK at $NDK (MEGLER_NDK names one)" >&2; exit 1; }
JOBS="${MEGLER_JOBS:-4}"
mkdir -p "$OUT/obj"

# <folder> <repository> <the commit that the tag is> <what of it, as sparse-checkout has it>
fetch() {
  local to="$OUT/$1" repo="$2" commit="$3"; shift 3
  if [ "$(git -C "$to" rev-parse HEAD 2> /dev/null || true)" != "$commit" ] || [ ! -f "$to/.megler-whole" ]; then
    rm -rf "${to:?}"
    git -c core.autocrlf=false -c advice.detachedHead=false clone -q --depth 1 --filter=blob:none --no-checkout -b $TAG "https://android.googlesource.com/platform/external/$repo" "$to" 2> >(grep -v 'is not a commit' >&2)
    [ "$(git -C "$to" rev-parse HEAD)" = "$commit" ] || { echo "$repo at $TAG is $(git -C "$to" rev-parse HEAD), not $commit" >&2; exit 1; }
    git -C "$to" config core.autocrlf false
    git -C "$to" config core.longpaths true
    git -C "$to" sparse-checkout init --no-cone 2> /dev/null
    printf '%s\n' "$@" > "$to/.git/info/sparse-checkout"
    git -C "$to" checkout -q
    touch "$to/.megler-whole"
  fi
}
fetch src pdfium 8bbfdf2fca7197a0eccfef7b6fc27c590a44e7f7 '/LICENSE' '/build/' '/constants/' '/core/' '/fpdfsdk/' '/fxjs/' '/public/' '/third_party/' \
  '!/third_party/libtiff/' '!/third_party/libpng16/' '!/third_party/yasm/' '!/fxjs/xfa/' '!/fpdfsdk/fpdfxfa/'
fetch freetype freetype 77482b9d046cb9b45f4083f41a364d83a9a6bb8a '/LICENSE*' '/docs/FTL.TXT' '/include/' '/src/' '!/src/tools/'
fetch libjpeg-turbo libjpeg-turbo 534cdf8a569733b8de6306a58da35506221511c4 '/*.c' '/*.h' '/LICENSE*' '/README*' '/simd/jsimd.h' '/simd/arm/'

COMMON=(--target=armv7a-linux-androideabi21 -march=armv7-a -mfpu=neon -mthumb -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections -fstack-protector-strong -femulated-tls
  -fno-strict-aliasing -DNDEBUG -DANDROID -w)
C=(-std=c99)
CXX=(-std=c++14 -fno-exceptions -fno-rtti -fvisibility-inlines-hidden)
P=(-DOPJ_STATIC -DPNG_PREFIX -DPNG_USE_READ_MACROS -DUSE_SYSTEM_ICUUC -DUSE_SYSTEM_LIBJPEG -DUSE_SYSTEM_ZLIB -DARCH_CPU_32_BITS -DARCH_CPU_ARMEL
  -DMEGLER_STAND_INS="$(cat $(find "$ROOT/tools/pdfium/include" -type f | sort) | cksum | cut -d' ' -f1)"
  -I"$ROOT/tools/pdfium/include" -I"$OUT/src" -I"$OUT/src/constants" -I"$OUT/src/third_party" -I"$OUT/freetype/include" -I"$OUT/freetype/include/freetype" -I"$OUT/libjpeg-turbo")

# The list of what is to be compiled: "<source> <object> <kind>".
LIST="$OUT/compile.txt"
: > "$LIST"
add() { local kind=$1 base=$2 f; shift 2; for f in "$@"; do echo "$base/$f $OUT/obj/$(basename "$base")/${f//\//_}.o $kind" >> "$LIST"; done; }
(
  cd "$OUT/src"
  find core/fdrm core/fpdfapi core/fpdfdoc core/fpdftext core/fxcodec core/fxcrt core/fxge -name '*.cpp' | grep -v -E '_(unittest|embeddertest)\.cpp$' | grep -v -E \
    '^core/(fpdfapi/parser/cpdf_seekablemultistream|fpdfapi/render/cpdf_windowsrenderdevice|fxcodec/progressivedecoder|fxcodec/(bmp|gif|png|tiff)/.*|fxcrt/(cfx_fileaccess_windows|cfx_memorystream|css/.*|cfx_.*xfa.*)|fxge/(cfx_unicodeencodingex|fx_ge_linux|dib/cfx_dibextractor|(apple|win32|skia)/.*))' \
    | grep -v -E 'unittests?/|_test' | sort > "$OUT/p.txt"
  ls fpdfsdk/*.cpp fpdfsdk/formfiller/*.cpp fpdfsdk/pwl/*.cpp fxjs/cjs_event_context_stub.cpp fxjs/cjs_runtimestub.cpp fxjs/ijs_runtime.cpp third_party/agg23/*.cpp third_party/skia_shared/*.cpp \
    third_party/base/debug/alias.cc \
    | grep -v -E '_(unittest|embeddertest)\.cpp$' >> "$OUT/p.txt"
  ls third_party/lcms/src/*.c third_party/libopenjpeg20/*.c | grep -v t1_generate_luts > "$OUT/pc.txt"
)
mapfile -t files < "$OUT/p.txt"; add p "$OUT/src" "${files[@]}"
mapfile -t files < "$OUT/pc.txt"; add pc "$OUT/src" "${files[@]}"
add ft "$OUT/freetype" src/base/{ftbase,ftbbox,ftbitmap,ftdebug,ftfstype,ftgasp,ftglyph,ftinit,ftmm,ftstroke,fttype1,ftsystem}.c src/{autofit/autofit,cid/type1cid,cff/cff,gzip/ftgzip,psaux/psaux,pshinter/pshinter,psnames/psnames,raster/raster,sdf/sdf,sfnt/sfnt,smooth/smooth,svg/svg,truetype/truetype,type1/type1}.c
add jpeg "$OUT/libjpeg-turbo" jaricom.c jcapimin.c jcapistd.c jcarith.c jccoefct.c jccolor.c jcdctmgr.c jchuff.c jcicc.c jcinit.c jcmainct.c jcmarker.c jcmaster.c jcomapi.c jcparam.c jcphuff.c jcprepct.c jcsample.c jctrans.c \
  jdapimin.c jdapistd.c jdarith.c jdatadst.c jdatasrc.c jdcoefct.c jdcolor.c jddctmgr.c jdhuff.c jdicc.c jdinput.c jdmainct.c jdmarker.c jdmaster.c jdmerge.c jdphuff.c jdpostct.c jdsample.c jdtrans.c jerror.c jfdctflt.c jfdctfst.c \
  jfdctint.c jidctflt.c jidctfst.c jidctint.c jidctred.c jmemmgr.c jmemnobs.c jpeg_nbits_table.c jquant1.c jquant2.c jutils.c simd/arm/aarch32/{jchuff-neon,jsimd}.c \
  simd/arm/{jccolor,jcgray,jcphuff,jcsample,jdcolor,jdmerge,jdsample,jfdctfst,jfdctint,jidctfst,jidctint,jidctred,jquanti}-neon.c
add p "$ROOT/tools/pdfium" megler_pdf.cpp

# A line of flags of each kind, for the compiler's own response files.
said() { local a; for a in "$@"; do printf '"%s"\n' "$a"; done; }
said "${COMMON[@]}" "${CXX[@]}" "${P[@]}" > "$OUT/p.rsp"
said "${COMMON[@]}" "${C[@]}" "${P[@]}" > "$OUT/pc.rsp"
said "${COMMON[@]}" "${C[@]}" -DDARWIN_NO_CARBON -DFT2_BUILD_LIBRARY -DFT_CONFIG_OPTION_SYSTEM_ZLIB -DFT_CONFIG_OPTION_USE_ZLIB -I"$OUT/freetype/include" > "$OUT/ft.rsp"
said "${COMMON[@]}" "${C[@]}" -DWITH_SIMD -DNO_GETENV -DNEON_INTRINSICS -I"$OUT/libjpeg-turbo" -I"$OUT/libjpeg-turbo/simd/arm" -I"$OUT/libjpeg-turbo/simd" > "$OUT/jpeg.rsp"

export BIN OUT
one() {
  local src=$1 obj=$2 kind=$3 cc=clang
  [ "$obj" -nt "$src" ] && [ "$obj" -nt "$OUT/$kind.rsp.same" ] && return 0
  [ "$kind" = p ] && cc=clang++
  mkdir -p "$(dirname "$obj")"
  "$BIN/$cc" "@$OUT/$kind.rsp" -c "$src" -o "$obj" 2> "$obj.txt" || { echo "FAILED $src"; head -5 "$obj.txt"; return 1; }
  rm -f "$obj.txt"
}
export -f one
for k in p pc ft jpeg; do cmp -s "$OUT/$k.rsp" "$OUT/$k.rsp.same" 2> /dev/null || cp "$OUT/$k.rsp" "$OUT/$k.rsp.same"; done
xargs -P "$JOBS" -L 1 bash -c 'one "$@"' _ < "$LIST" || { echo "build-pdfium: not everything compiled" >&2; exit 1; }

# What the natives do not reach is left out: they are the only thing exported.
printf '{ global: Java_megler_Pdfium_*; local: *; };\n' > "$OUT/exports.txt"
cut -d' ' -f2 "$LIST" | sed 's/.*/"&"/' > "$OUT/link.rsp"
rm -f "$OUT/libmegler_pdf.so"
"$BIN/clang++" --target=armv7a-linux-androideabi21 -march=armv7-a -mthumb -shared -fuse-ld=lld -static-libstdc++ -Wl,-soname,libmegler_pdf.so -Wl,--no-undefined -Wl,--gc-sections -Wl,--icf=all -Wl,--hash-style=both \
  -Wl,--pack-dyn-relocs=none -Wl,-z,max-page-size=4096 -Wl,--exclude-libs,ALL -Wl,--version-script="$OUT/exports.txt" -Wl,--fatal-warnings -Wl,-s "@$OUT/link.rsp" -ljnigraphics -lz -llog -lm -o "$OUT/libmegler_pdf.so"
"$BIN/llvm-readelf" -d "$OUT/libmegler_pdf.so" | grep NEEDED | sed 's/.*\[/  needs /; s/\]//'
"$BIN/llvm-readelf" -lW "$OUT/libmegler_pdf.so" | grep -q " TLS " && { echo "it has thread-local memory of the linker's (PT_TLS)" >&2; exit 1; }
echo "built build/pdfium/libmegler_pdf.so ($(($(stat -c%s "$OUT/libmegler_pdf.so") / 1024)) KB, $(wc -l < "$LIST") sources)"
