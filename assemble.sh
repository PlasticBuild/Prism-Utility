#!/usr/bin/env bash
# Build from a clean checkout on Linux x86_64 using JDK 21 + Rust 1.90.
set -eu -o pipefail
cd "$(dirname "$0")"
umask 077
export JDK="${JAVA_HOME:-$(dirname "$(dirname "$(realpath "$(command -v javac)")")")}"
export PATH="$JDK/bin:$PATH"
export TOOLS="$PWD/.cache/tools" RIPPLE_DIR="$PWD/.cache/ripple" KOTLIN_HOME="$PWD/.cache/kotlinc"
mkdir -p "$TOOLS" "$RIPPLE_DIR"
get(){
  local dest="$1" url="$2" sum="$3"
  if ! test -f "$dest"; then
    curl -fsSL --retry 3 "$url" -o "$dest.partial"
    echo "$sum  $dest.partial" | sha256sum --check -
    mv "$dest.partial" "$dest"
  fi
  echo "$sum  $dest" | sha256sum --check -
}
maven=https://repo.maven.apache.org/maven2
get "$TOOLS/bt.zip" https://dl.google.com/android/repository/build-tools_r36_linux.zip 5d9ac77fb6ff43d9da518a337b4fcf8f9097113df531d99ccefe80ef7ce8250b
get "$TOOLS/android.jar" https://raw.githubusercontent.com/Sable/android-platforms/master/android-36/android.jar d9eb9da824d9e247a352f570f01e1169e725b2954bca9e283a71786c59b59f9a
get .cache/k.zip https://github.com/JetBrains/kotlin/releases/download/v2.2.21/kotlin-compiler-2.2.21.zip a623871f1cd9c938946948b70ef9170879f0758043885bbd30c32f024e511714
get "$TOOLS/ff.aar" "$maven/dev/ffmpegkit-maintained/ffmpeg-kit-full-gpl/8.1.9/ffmpeg-kit-full-gpl-8.1.9.aar" 72094919ac812598ec3f77ba2631e5b2dbd50b1daa98dfa64e9fc565f2b52ede
get "$TOOLS/except.jar" "$maven/com/arthenica/smart-exception-java/0.2.1/smart-exception-java-0.2.1.jar" 5b96aaa5f191dedbef72fb0c38f1a2b01807920afc0d92a75a2acd6e0cc7703c
get "$TOOLS/exception-common.jar" "$maven/com/arthenica/smart-exception-common/0.2.1/smart-exception-common-0.2.1.jar" 1cad0fb4dfa01755a014331b5ed199281d2c3fab5aca5c9d7abd0b41d0ec3f7b
get "$TOOLS/gson-annotations.jar" "$maven/com/google/errorprone/error_prone_annotations/2.41.0/error_prone_annotations-2.41.0.jar" a56e782b5b50811ac204073a355a21d915a2107fce13ec711331ad036f660fcc
get "$TOOLS/gson.jar" "$maven/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar" dd0ce1b55a3ed2080cb70f9c655850cda86c206862310009dcb5e5c95265a5e0
get "$TOOLS/zxing.jar" "$maven/com/google/zxing/core/3.5.4/core-3.5.4.jar" 71de5d89341b5fcf5dd89da7f44e84d825d0e084cdf3ec77c9abe26b0f0ceb13
get "$RIPPLE_DIR/app.apk" https://github.com/PlasticBuild/Ripple-AI/releases/download/build84-vc225/Ripple-Build84-vc225.apk c0a87b77711bee4ac2ebb38e935b75db1b9d0035cb503906c9af8b6f7139aae9
unzip -qo .cache/k.zip -d .cache
unzip -qo "$TOOLS/bt.zip" -d "$TOOLS"
unzip -qo "$TOOLS/ff.aar" -d "$TOOLS/ff"
unzip -p "$RIPPLE_DIR/app.apk" assets/document-tools-pack.zip > "$RIPPLE_DIR/pack.zip"
export KEYSTORE="${KEYSTORE:-$PWD/.cache/test.p12}" PASSFILE="${PASSFILE:-$PWD/.cache/test.pass}"
if [[ ! -f "$KEYSTORE" && "$KEYSTORE" == "$PWD/.cache/test.p12" && "$PASSFILE" == "$PWD/.cache/test.pass" ]];then
    openssl rand -hex 32 > "$PASSFILE"
    keytool -genkeypair -alias prism -dname 'CN=Prism local build' -keystore "$KEYSTORE" -storepass:file "$PASSFILE" -keyalg RSA -keysize 3072 -validity 10000
fi
case "${1:-arm64-v8a}" in
  arm64-v8a) bash native/build.sh ;;
  x86_64) TARGET=x86_64-linux-android OUTPUT_DIR=../lib/x86_64 bash native/build.sh ;;
  *) echo "Expected arm64-v8a or x86_64" >&2; exit 2 ;;
esac
bash build.sh "${1:-arm64-v8a}"
