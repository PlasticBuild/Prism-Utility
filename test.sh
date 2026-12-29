#!/bin/bash
set -eu -o pipefail
cd "$(dirname "$0")"
root="$PWD"
t="${TOOLS:-$root/.cache/tools}"
kc="${KOTLIN_HOME:-$root/.cache/kotlinc}"
rip="${RIPPLE_DIR:-$root/.cache/ripple}"
python3 tests/check_apk.py out/arm64-v8a/Prism-Utility-0.5.0.apk "$rip/app.apk"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
curl -fsSL --retry 3 https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar -o "$tmp/json.jar"
echo "3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796  $tmp/json.jar" | sha256sum -c -
cp="$tmp/json.jar:$t/gson.jar:$t/zxing.jar:$t/android.jar"
javac -cp "$tmp/json.jar" -d "$tmp" java/UpdateRelease.java tests/UpdateTest.java
java -cp "$tmp:$tmp/json.jar" com.plasticbuild.prism.UpdateTest
"$kc/bin/kotlinc" -jvm-target 17 -cp "$cp" -d "$tmp/tools.jar" pine/*.kt tests/PineTest.kt java/LibraryView.java java/FileHistory.java
java -cp "$tmp/tools.jar:$cp:$kc/lib/kotlin-stdlib.jar" com.plasticbuild.prism.PineTestKt
archive_cp="$t/android.jar:$t/archive/classes.jar:$t/zip4j.jar:$t/compress.jar:$t/cio.jar:$t/lang.jar:$t/xz.jar"
javac --release 17 -encoding UTF-8 -cp "$archive_cp" -d "$tmp" java/{ArchiveEngine,NativeArchives}.java tests/pages/ArchiveCheck.java
java -cp "$tmp:$archive_cp" com.plasticbuild.prism.ArchiveCheck "$tmp/archives"
javac -d "$tmp" java/Commands.java java/Tracks.java java/MixGraph.java tests/CommandTest.java tests/MixTest.java
cd "$tmp"
java CommandTest
java com.plasticbuild.prism.MixTest
