#!/usr/bin/env bash
# Run only on the disposable test AVD. Never install test data on a personal device.
set -euo pipefail
cd "$(dirname "$0")/../.."
adb shell wm size 480x800
adb shell wm density 160
adb install -r out/x86_64/Prism-Utility-*.apk
adb install -r -t out/page-tests/PagesTest.apk
adb install -r -t out/pdf-tests/PdfTest.apk
adb shell am instrument -w com.plasticbuild.prism.pages/.PagesTest | tee out/pages.log
python3 tests/pdf/groups.py "$@" > out/groups.txt
failed=0
restarts=0
ensure_emulator(){
    if [[ $(adb get-state 2>/dev/null || true) == device ]];then return;fi
    # A runner can lose the entire virtual machine. Resume using the same test data.
    [[ "${GITHUB_ACTIONS:-}" == true && "$restarts" -lt 5 ]] || return 1
    restarts=$((restarts+1))
    echo "Restoring test AVD after connection loss, attempt $restarts"
    "$ANDROID_HOME/emulator/emulator" -avd test -port 5554 -no-window -no-snapshot -noaudio -no-boot-anim -no-metrics -camera-back none -gpu off -feature -Vulkan >"out/boot$restarts.log" 2>&1 </dev/null &
    for i in {1..70};do
        if [[ "$(timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]];then
            adb shell input keyevent 82
            return 0
        fi
        sleep 2
    done
    tail -12 "out/boot$restarts.log"
    return 1
}
instrument(){
    local list="$1" count="$2" log="$3"
    ensure_emulator </dev/null
    echo "Testing $list"
    timeout 480 adb shell am instrument -w -e count "$count" -e mode "$list" com.plasticbuild.prism.batch/.Batch </dev/null |
        tee "$log" | grep --line-buffered -v 'QA!bytes ' || true
}
# First verify page scripts in WebView independently of sample conversions.
all=$(paste -sd, out/groups.txt)
instrument "$all" -3 out/open.log
grep -q 'QA!done' out/open.log || failed=1
idx=0
while read -r list <&3; do
    idx=$((idx+1))
    log="out/android-$idx.log"
    instrument "$list" 2 "$log"
    python3 tests/pdf/check.py "$log" "$list" || failed=1
    grep -q 'QA!done' "$log" || failed=1
done 3< out/groups.txt
grep -q 'PASS: all five' out/pages.log
test "$idx" -gt 0
exit "$failed"
