#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
root="$PWD"
t="${TOOLS:-$root/.cache/tools}"
bt="$t/android-16"
out="$root/out/pdf-tests"
mkdir -p "$out"/{classes,dex,assets}
cp tests/pdf/{pdf,runner,batch}.js "$out/assets/"
if test -f tests/pdf/custom.js;then cat tests/pdf/custom.js >> "$out/assets/pdf.js";fi
python3 tests/pdf/fixtures.py "$out/assets/fixtures.json"
(
  cd "$out"
  python3 "$root/tests/pdf/sample.py"
  # Disposable certificate for the signature test, unrelated to any APK identity.
  openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=PDF QA" -keyout temp.key -out temp.crt 2>/dev/null
  openssl pkcs12 -export -in temp.crt -inkey temp.key -out temp.p12 -passout pass:test-only
  python3 - <<'PY'
import json, base64, pathlib
p = pathlib.Path("assets/fixtures.json")
cases = json.loads(p.read_text())
cases["samples"] = json.loads(pathlib.Path("fixtures.json").read_text())
cases["samples"]["cert"] = base64.b64encode(pathlib.Path("temp.p12").read_bytes()).decode()
p.write_text(json.dumps(cases))
PY
  rm -f temp.key temp.crt temp.p12
)
"$bt/aapt2" link -o "$out/raw.apk" --manifest tests/pdf/AndroidManifest.xml -I "$t/android.jar" -A "$out/assets"
javac --release 17 -encoding UTF-8 -cp "$t/android.jar" -d "$out/classes" tests/pdf/Batch.java
jar cf "$out/test.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 32 --lib "$t/android.jar" --output "$out/dex" "$out/test.jar"
(cd "$out/dex";zip -q "$out/raw.apk" classes.dex)
"$bt/zipalign" -f 4 "$out/raw.apk" "$out/aligned.apk"
"$bt/apksigner" sign --ks "${KEYSTORE:-$root/.cache/test.p12}" --ks-pass "file:${PASSFILE:-$root/.cache/test.pass}" --out "$out/PdfTest.apk" "$out/aligned.apk"
"$bt/apksigner" verify "$out/PdfTest.apk"
