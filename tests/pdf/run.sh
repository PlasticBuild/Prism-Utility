#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
adb shell wm size 480x800
adb shell wm density 160
adb logcat -v brief -s chromium:E AndroidRuntime:E >out/errors.log 2>&1 &
adb install -r out/x86_64/Prism-Utility-*.apk
adb install -r -t out/page-tests/PagesTest.apk
adb install -r -t out/pdf-tests/PdfTest.apk
adb shell am instrument -w com.plasticbuild.prism.pages/.PagesTest | tee out/pages.log
# Close each small batch before testing more documents, like returning to the app.
python3 tests/pdf/groups.py "$@" > out/groups.txt
failed=0
idx=0
while read -r list <&3; do
    idx=$((idx+1))
    log="out/android-$idx.log"
    echo "Testing $list"
    timeout 480 adb shell am instrument -w -e count 1 -e mode "$list" com.plasticbuild.prism.batch/.Batch </dev/null |
        tee "$log" | grep --line-buffered -v 'QA!bytes ' || failed=1
    python3 tests/pdf/check.py "$log" "$list" || failed=1
    grep -q 'QA!done' "$log" || failed=1
    adb get-state || { tail -30 out/errors.log | cut -c1-220; free -h; df -h .; sudo dmesg |grep -Ei "killed process|out of memory|segfault" | tail -8; exit 1; }
done 3< out/groups.txt
grep -q 'PASS: all five' out/pages.log
test "$idx" -gt 0
exit "$failed"
