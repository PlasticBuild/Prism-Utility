# Prism Utility

An Android toolbox with offline conversion tools for phones and foldables. Prism combines a video and audio editor with the PDF workspace and local utilities from [Ripple AI](https://github.com/PlasticBuild/Ripple-AI).

**0.2.1 • ARM64 test build • Android 12L or newer**

### What you can do

- **Video** — convert, trim, remove intervals, split into parts, join clips, adjust speed, reverse video or audio, compress to a target size, and add intro or outro clips.
- **Audio** — extract audio from video, convert, cut, and join. Edit tags, adjust volume, change sampling and channel settings, or select another track.
- **Editing** — use the visual crop and trim controls, rotate or flip, attach audio and text subtitles, save presets, and render a short preview.
- **PDF Editing** — open 125 individual PDF editing, conversion, and workflow tools directly from Home. The APK includes its offline assets, fonts, and English and Turkish OCR data.
- **Pine Tools** — open 112 individual utilities for text, numbers, colors, dates, files and images directly from Home. This is the Ripple collection, independent of the PineTools website.

All 248 tool destinations are on one scrolling Home page, with a single search field. Each tile opens its editor directly. For media, choose one or more files, then tap **Preview** or **Export**. For joins, hold a filename and drag to reorder. Tap **Advanced controls** for track selection, video filters and tags. Files go to **Downloads/Prism** by default. The Files tab can open, share, rename or remove exports.

### How it works

The Rust planner chooses among eligible routes, estimates size, and orders batches. Compatible conversions can copy streams without re-encoding. Straightforward MP4 exports can use Android MediaCodec and OpenGL ES for hardware encoding and scaling. FFmpeg handles complex filters, unsupported combinations and software fallback. Available hardware encoders depend on the device. Look under **Settings → Hardware encoders**.

Prism uses Android's document picker and a foreground service for media exports. Internet access is limited by design to GitHub release checks and downloads; media processing uses local inputs and PDF network requests are blocked. The optional updater checks once per day on foreground entry. Settings → Check for updates also checks manually. Before installation Prism checks the release SHA-256, package name, version and signing certificate. Android asks for permission and confirmation. The document workspace runs inside Android System WebView. Large jobs can require significant free storage for temporary output and source staging.

### Test-build limits

- This release targets the core toolset. Exact parity across all settings, languages, codecs, HDR metadata and device layouts has not been established.
- Previews are short compatibility renders. They do not show the precise compression artifacts of a particular hardware encoder. Target size is an estimate. AV1 uses hardware where available or libaom in software.
- The document pack makes the APK large. Some browser-based PDF tools rely on WebAssembly and WebView support. The PDF host accepts up to 32 input files and 512 MiB per output. Test sensitive edits on copies.
- Pine tools have separate memory limits of 12 MiB per file, 24 MiB total, six files and roughly four megapixels per image. The fit option can reduce large photos.
- No performance claims are based on physical Galaxy Z TriFold testing.

### Build on Linux x86-64

Use JDK 21, Python 3, Bash, curl, unzip, OpenSSL, and Rust 1.90.0. Install Rust with rustup. Android build tools, API 36 stubs, Kotlin and dependencies are downloaded with pinned hashes. The build also downloads Ripple Build 84 to extract its matching document bundle and OCR models. It does not install Ripple. Allow several GB for dependencies and intermediate APKs.

```sh
rustup toolchain install 1.90.0 --profile minimal
rustup target add --toolchain 1.90.0 aarch64-linux-android
RUSTUP_TOOLCHAIN=1.90.0 bash assemble.sh
```

The signed APK is written to `out/arm64-v8a/Prism-Utility-0.2.1.apk`. The script creates a local test identity in the ignored `.cache` folder. Keep that identity for your own upgrades. To use your own keystore, set `KEYSTORE` and `PASSFILE` to absolute paths before building. Never commit those files.

### Tests

With desktop FFmpeg and ffprobe installed, run `bash test.sh` after building. The tests inspect APK content and native binaries, exercise desktop FFmpeg exports, run Pine text and file operations, and validate image operation settings. See [planner tests](native/README.md) for separate JNI checks. Desktop tests do not establish device codec compatibility.

See [component credits](NOTICE.md) and the [GPLv3 license text](LICENSE).
