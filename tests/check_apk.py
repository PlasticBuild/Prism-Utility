"""Validate the APK contents against Ripple's signed upstream asset manifest."""
import hashlib
import json
import re
from pathlib import Path
import struct
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as apk, zipfile.ZipFile(sys.argv[2]) as ripple:
    entries = apk.namelist()
    assert len(set(entries)) == len(entries)
    assert apk.testzip() is None
    docs = json.loads(ripple.read("assets/document-tools-pack.json"))["entries"]
    for item in docs:
        data = apk.read("assets/" + item["path"])
        assert len(data) == item["bytes"]
        assert hashlib.sha256(data).hexdigest() == item["sha256"], item["path"]
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    from pdf_overlays import PATCHES, overlay
    host = (Path(__file__).resolve().parents[1] / "java" / "PdfActivity.java").read_text()
    assert set(n[17:] for n in entries if n.startswith("assets/prism-pdf/")) == set(PATCHES)
    for path in PATCHES:
        assert f'path.equals("{path}")' in host, path
        original = apk.read('assets/offline-pdf/' + path)
        patched = apk.read('assets/prism-pdf/' + path)
        assert patched != original and patched == overlay(path, original)
    # The native dashboard must cover every standalone PDF destination.
    source = Path(__file__).resolve().parents[1] / "java" / "PdfCatalog.java"
    paths = re.findall(r'"([a-z0-9-]+[.]html)"', source.read_text())
    assert len(paths) == len(set(paths)) == 126
    standalone = {n.removeprefix("assets/offline-pdf/") for n in entries
                  if re.fullmatch(r"assets/offline-pdf/[a-z0-9-]+[.]html", n)}
    assert set(paths) == standalone - {"index.html", "ripple-assistant-pdf.html", "ripple-credits.html", "licensing.html"}
    aliases = json.loads(apk.read("assets/offline-pdf/ripple-shared-assets.json"))["aliases"]
    for item in aliases:
        data = apk.read("assets/offline-pdf/" + item["canonicalSource"])
        assert hashlib.sha256(data).hexdigest() == item["sha256"]
    for lang in ("eng", "tur"):
        n = "assets/ocr-quality/" + lang + ".traineddata"
        assert apk.read(n) == ripple.read(n)
    native = [x for x in entries if x.endswith(".so")]
    assert len(native) == 12 and "lib/arm64-v8a/libarchive-jni.so" in native and "lib/arm64-v8a/libplanner.so" in native
    for lib in native:
        binary = apk.read(lib)
        assert binary[:5] == b"\x7fELF\x02" and struct.unpack_from("<H",binary,18)[0] == 183
        phoff = struct.unpack_from("<Q",binary,32)[0]
        size, count = struct.unpack_from("<HH",binary,54)
        for ph in range(phoff,phoff+size*count,size):
            if struct.unpack_from("<I",binary,ph)[0] == 1:
                assert struct.unpack_from("<Q",binary,ph+48)[0] >= 16384, lib
    dex = b"".join(apk.read(x) for x in entries if re.fullmatch(r"classes[0-9]*[.]dex", x))
    for dependency in ("com/arthenica/smartexception/PackageLoader","com/arthenica/ffmpegkit/FFmpegKit","com/google/zxing/BarcodeFormat","com/google/gson/Gson","kotlin/jvm/internal/Intrinsics"):
        assert ("L"+dependency+";").encode() in dex, dependency
    for component in ("Main","ArchiveActivity","ArchiveEngine","ExportService","PdfActivity","PhotoActivity","PhotoEngine","PhotoEditor","HomeLayout","MediaEditor","TrackStudio","TrackCanvas","MixGraph","TrackMonitor","Tracks","PineActivity","Dashboard","PdfCatalog","Planner","Hardware","Timeline","Commands","Media","LibraryView"):
        assert ("Lcom/plasticbuild/prism/" + component + ";").encode() in dex
    print(len(docs),"document assets,",len(aliases),"shared aliases,",len(native),"ARM64 libraries and both OCR models validated.")
