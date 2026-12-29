#!/usr/bin/env bash
# Run on a disposable CI emulator only.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
adb shell wm size 480x800
adb shell wm density 160
adb install -r --no-incremental out/x86_64/Prism-Utility-*.apk
adb install -r -t out/page-tests/PagesTest.apk
adb shell appops set --uid com.plasticbuild.prism MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant com.plasticbuild.prism android.permission.POST_NOTIFICATIONS
mkdir -p out/samples
(cd out/samples && python3 - <<'PY'
import pymupdf, imageio_ffmpeg, subprocess
from PIL import Image
from pathlib import Path
Image.new("RGB",(100,60),(25,130,180)).save("prism-sample.png")
Path("prism-sample.txt").write_text("Prism sample text")
doc=pymupdf.open()
for i in range(3):
    page=doc.new_page(width=260,height=336)
    page.insert_text((25,50),"Page %d"%(i+1))
doc.save("prism-sample.pdf")
ff=[imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-f','lavfi','-i','sine=duration=1:sample_rate=48000']
subprocess.run(ff+['prism-sample.wav'],check=True)
for name,hz in [('tone',880),('high',1320)]:
    subprocess.run(ff[:-1]+[f'sine=frequency={hz}:duration=1:sample_rate=48000',f'prism-{name}.wav'],check=True)
subprocess.run(ff[:-1]+['color=red:s=192x108:r=8:d=1','-c:v','libx264','prism-red.mp4'],check=True)
subprocess.run(ff+['-f','lavfi','-i','testsrc2=s=192x108:r=8:d=1','-c:v','libx264','-c:a','aac','prism-sample.mp4'],check=True)
PY
)
adb shell mkdir -p /sdcard/Download
adb push out/samples/* /sdcard/Download/
failed=0
adb shell am instrument -w com.plasticbuild.prism.pages/.PagesTest | tee out/pages.log || failed=1
grep -q 'PASS: all seven' out/pages.log || failed=1
check_swipe_navigation(){
    local log="out/swipe-$1.log"
    timeout 90 adb shell am instrument -w com.plasticbuild.prism.pages/.SwipeTest | tee "$log" || failed=1
    grep -q 'PASS: swipe navigation' "$log" || failed=1
    if [[ "$1" == phone ]];then grep -q 'Files filters retained' "$log" || failed=1;fi
}
adb shell wm size 390x844
sleep 2
check_swipe_navigation phone
adb shell wm size 480x800
sleep 2
for mode in home-edit home-reset files av1 pine photos editors mix fold pdf wide spacing-wide spacing-phone spacing-compact spacing-no-access appearance help pdf-theme archives archives-wide archivetypes;do
    if [[ "$mode" == wide ]];then adb shell wm size 1200x900; sleep 2; check_swipe_navigation wide;fi
    case "$mode" in
        home-edit) adb shell wm size 480x1120; sleep 2;;
        home-reset) adb shell wm size 1200x900; sleep 2;;
        files) adb shell wm size 480x800; sleep 2;;
        archives) adb shell wm size 480x900; sleep 2;;
        archives-wide) adb shell wm size 1200x900; sleep 2;;
        spacing-phone) adb shell wm size 411x1050; adb shell settings put system font_scale 1.3; sleep 2;;
        spacing-compact) adb shell wm size 900x440; adb shell settings put system font_scale 1.0; sleep 2;;
        pdf-theme) adb shell appops set --uid com.plasticbuild.prism MANAGE_EXTERNAL_STORAGE allow; sleep 1;;
        spacing-no-access) adb shell wm size 411x1050; adb shell appops set --uid com.plasticbuild.prism MANAGE_EXTERNAL_STORAGE deny; sleep 2;;
    esac
    echo "Running $mode"
    timeout 205 adb shell am instrument -w -e mode "$mode" com.plasticbuild.prism.pages/.FilesTest | tee "out/$mode.log" || failed=1
    if ! grep -q "PASS: mode $mode" "out/$mode.log";then
        failed=1
        adb logcat -d -s AndroidRuntime:E chromium:E | tail -40 || true
    fi
done
mkdir -p out/layouts
adb pull /sdcard/Android/data/com.plasticbuild.prism/files/qa-layouts/. out/layouts/ || echo "Screen captures unavailable on this image"
exit "$failed"
