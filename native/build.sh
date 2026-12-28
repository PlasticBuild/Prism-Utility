#!/usr/bin/env bash
# Prerequisites: standard rustup toolchain with aarch64-linux-android.
# A bare no_std cdylib with a primitive-only JNI ABI needs neither the NDK nor Cargo.
set -euo pipefail
cd "$(dirname "$0")"
rustcBin="${RUSTC:-rustc}"
host="$("$rustcBin" -vV | sed -n 's/^host: //p')"
lld="$("$rustcBin" --print sysroot)/lib/rustlib/$host/bin/rust-lld"
out="${OUTPUT_DIR:-../lib/arm64-v8a}"
target="${TARGET:-aarch64-linux-android}"
mkdir -p "$out"
tests="$(mktemp -d)"
trap 'rm -rf "$tests"' EXIT
"$rustcBin" --edition=2021 --test planner.rs -o "$tests/check"
"$tests/check"
"$rustcBin" --edition=2021 -C opt-level=2 -C panic=abort -C strip=symbols \
  --target "$target" --crate-type cdylib -C lto=fat -C codegen-units=1 \
  -C linker="$lld" -C linker-flavor=ld.lld \
  -C link-args='-z max-page-size=16384 -z common-page-size=16384 -z noexecstack -z relro -z now -soname libplanner.so --no-undefined' \
  planner.rs -o "$out/libplanner.so"
if command -v readelf >/dev/null; then
  readelf -lW "$out/libplanner.so" | awk '$1 == "LOAD" {print; if ($NF != "0x4000") exit 1}'
  readelf --dyn-syms -W "$out/libplanner.so" | grep 'Java_com_plasticbuild_prism_Planner'
fi
