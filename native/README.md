# Prism export planner

This Rust library plans an export and orders a batch. The Android and FFmpeg
engines perform actual media decoding, filtering and encoding. The planner
receives hardware eligibility from Android. It does not infer codec support
from the name or model of the phone.

## Build

The pinned test compiler was Rust 1.90.0. Install a standard Rust distribution
with rustup on a Linux x86-64 build host. Run from the project root.

```sh
rustup toolchain install 1.90.0 --profile minimal
rustup target add --toolchain 1.90.0 aarch64-linux-android
RUSTUP_TOOLCHAIN=1.90.0 bash native/build.sh
```

The script first runs Rust tests and then writes lib/arm64-v8a/libplanner.so.
It uses the Rust distribution's rust-lld and the standard Android JNI ABI. The
planner has no dependencies beyond core. Preserve the class name and both
native method names in Java if applying code shrinking.

## JNI test

On a Linux x86-64 host with JDK 17 or later the dependency-free Android x86-64
ELF can be tested directly via the host JVM. Leave this test ABI outside the APK.

```sh
rustup target add --toolchain 1.90.0 x86_64-linux-android
test_dir="$(mktemp -d)"
OUTPUT_DIR="$test_dir" TARGET=x86_64-linux-android RUSTUP_TOOLCHAIN=1.90.0 bash native/build.sh
javac -d "$test_dir" java/Planner.java native/PlannerCheck.java
java -Xcheck:jni -cp "$test_dir" -Djava.library.path="$test_dir" PlannerCheck
```

## Limits

A size target is estimated from duration and audio bitrate with 2.5% and
4 KiB set aside for muxing. Actual container overhead, encoder rate control,
variable frame rates and additional streams can change the file size. A target
below the available audio budget plus 64 kb/s video, or one with unknown
duration, sets the infeasibility flag. A conversion with a size target never
selects a direct stream copy. Unconstrained quality suggestions are heuristics,
not device benchmarks.
