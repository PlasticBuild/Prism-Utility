#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
root="$PWD"
t="${TOOLS:-$root/.cache/tools}"
bt="$t/android-16"
out="$root/out/page-tests"
mkdir -p "$out"/{classes,dex}
"$bt/aapt2" link -o "$out/raw.apk" --manifest tests/pages/AndroidManifest.xml -I "$t/android.jar"
javac --release 17 -encoding UTF-8 -cp "$t/android.jar:$root/out/x86_64/app.jar" -d "$out/classes" tests/pages/*.java tests/Av1Check.java
jar cf "$out/test.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 32 --lib "$t/android.jar" --output "$out/dex" "$out/test.jar"
python3 - "$out" <<'PY'
import sys, zipfile
from pathlib import Path
out = Path(sys.argv[1])
with zipfile.ZipFile(out / "raw.apk", "a") as apk:
    apk.write(out / "dex" / "classes.dex", "classes.dex")
PY
"$bt/zipalign" -f -P 16 4 "$out/raw.apk" "$out/aligned.apk"
"$bt/apksigner" sign --ks "${KEYSTORE:-$root/.cache/test.p12}" --ks-pass "file:${PASSFILE:-$root/.cache/test.pass}" --out "$out/PagesTest.apk" "$out/aligned.apk"
"$bt/apksigner" verify "$out/PagesTest.apk"
