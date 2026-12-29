#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$(realpath "${JDK:-../jdk}")/bin:$PATH"
t=$(realpath "${TOOLS:-../tool}")
bt="$t/android-16"
abi=${1:-arm64-v8a}
out=out/$abi
mkdir -p "$out"
rm -rf "$out/classes" "$out/gen"
mkdir -p "$out/"{classes,gen,dex}
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" compile --dir "$t/ff/res" -o "$out/ffres.zip"
"$bt/aapt2" link -o "$out/base.apk" --manifest AndroidManifest.xml -I "$t/android.jar" -A assets --java "$out/gen" --extra-packages com.arthenica.ffmpegkit "$out/res.zip" "$out/ffres.zip"
kc=${KOTLIN_HOME:-../kotlinc}
if [[ ! -f "$out/pine.jar" ]] || [[ -n "$(find pine -name '*.kt' -newer "$out/pine.jar" -print -quit)" ]];then bash pinebuild.sh "$out" "$t"; fi
arch=( "$t/archive/classes.jar" "$t/zip4j.jar" "$t/compress.jar" "$t/cio.jar" "$t/lang.jar" "$t/xz.jar" )
archive_cp=$(IFS=:; echo "${arch[*]}")
javac -encoding UTF-8 --release 17 -classpath "$archive_cp:$t/android.jar:$t/ff/classes.jar:$t/except.jar:$t/exception-common.jar:$t/gson-annotations.jar:$out/pine.jar:$t/gson.jar:$t/zxing.jar:$kc/lib/kotlin-stdlib.jar" -d "$out/classes" java/*.java $(find "$out/gen" -name '*.java')
jar cf "$out/app.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 32 --lib "$t/android.jar" --output "$out/dex" "${arch[@]}" "$out/app.jar" "$t/ff/classes.jar" "$t/except.jar" "$t/exception-common.jar" "$t/gson-annotations.jar" "$out/pine.jar" "$t/gson.jar" "$t/zxing.jar" "$kc/lib/kotlin-stdlib.jar"
python3 - "$out" "$abi" "$t" <<'PY'
import os,sys,pathlib,zipfile,hashlib
o,abi,t=sys.argv[1:];o=pathlib.Path(o)
with zipfile.ZipFile(o/'base.apk','a') as z:
 for d in (o/'dex').glob('*.dex'): z.write(d,d.name)
 for f in (pathlib.Path(t)/'ff/jni'/abi).glob("*.so"): z.write(f,'lib/'+abi+'/'+f.name)
 z.write(pathlib.Path(t)/'archive/jni'/abi/'libarchive-jni.so','lib/'+abi+'/libarchive-jni.so')
 for component in ('compress','lang','cio'):
  with zipfile.ZipFile(pathlib.Path(t)/(component+'.jar')) as lib:
   z.writestr('assets/archive-notices/'+component+'-NOTICE.txt',lib.read('META-INF/NOTICE.txt'))
   if component=='compress': z.writestr('assets/archive-notices/Apache-2.0.txt',lib.read('META-INF/LICENSE.txt'))
 if os.getenv('QUICK_TEST') != '1':
  ripple=pathlib.Path(os.environ.get('RIPPLE_DIR','../ripple'))
  with zipfile.ZipFile(ripple/'app.apk') as rippleApk:
   for n in rippleApk.namelist():
    if n in ('assets/ocr-quality/eng.traineddata','assets/ocr-quality/tur.traineddata') or n.startswith("assets/offline-pdf/"):
     z.writestr(n,rippleApk.read(n),zipfile.ZIP_DEFLATED,2)
  assert hashlib.sha256((ripple/'pack.zip').read_bytes()).hexdigest()=="30cb660782a4efef48bd56228a80601c7d7ff048c94226bbb96ee41d3c32b9a8"
  with zipfile.ZipFile(ripple/'pack.zip') as pack:
   for n in pack.namelist():
    assert n.startswith('offline-pdf/') and '..' not in n.split('/')
    z.writestr('assets/'+n,pack.read(n),zipfile.ZIP_DEFLATED,2)
  from pdf_overlays import PATCHES, overlay
  for path in PATCHES:
   z.writestr('assets/prism-pdf/'+path,overlay(path,z.read('assets/offline-pdf/'+path)),zipfile.ZIP_DEFLATED,2)
 z.write('lib/'+abi+'/libplanner.so','lib/'+abi+'/libplanner.so')
PY
"$bt/zipalign" -f -P 16 4 "$out/base.apk" "$out/aligned.apk"
: "${KEYSTORE:=../prism-test.p12}"
: "${PASSFILE:=../prism-test.pass}"
"$bt/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$PASSFILE" --out "$out/Prism-Utility-0.5.0.apk" "$out/aligned.apk"
"$bt/apksigner" verify --verbose "$out/Prism-Utility-0.5.0.apk"
"$bt/zipalign" -c -P 16 4 "$out/Prism-Utility-0.5.0.apk"
