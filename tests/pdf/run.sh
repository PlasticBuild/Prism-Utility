#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
adb install -r out/x86_64/Prism-Utility-*.apk
adb install -r -t out/page-tests/PagesTest.apk
adb install -r -t out/pdf-tests/PdfTest.apk
adb shell am instrument -w com.plasticbuild.prism.pages/.PagesTest | tee out/pages.log
adb shell am instrument -w -e count 2 -e mode "${1:-all}" com.plasticbuild.prism.batch/.Batch |
    tee out/android.log | grep --line-buffered -v 'QA!bytes '
python3 tests/pdf/check.py out/android.log "$@"
grep -q 'PASS: all five' out/pages.log
grep -q 'QA!done' out/android.log
