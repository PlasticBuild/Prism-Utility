# Prism Utility

An Android toolbox with offline conversion tools for phones and foldables. Prism combines video, audio, photo and PDF editors with local utilities from [Ripple AI](https://github.com/PlasticBuild/Ripple-AI).

**0.5.0 • ARM64 test build • Android 12L or newer**

### What you can do

- **Video** — convert, trim, remove intervals, split into parts, join clips, adjust speed, reverse video or audio, compress to a target size, and add intro or outro clips.
- **Audio** — extract audio from video, convert, cut, and join. Edit tags, adjust volume, change sampling and channel settings, or select another track.
- **Video Editor** — trim and arrange ranges, crop or rotate, adjust speed and color, apply looks, add timed text, fade audio and video, and mix in a soundtrack.
- **Audio Editor** — select ranges on a waveform, change playback speed, adjust three EQ bands, remove noise, compress, normalize, fade and mix a second track. Open multitrack to combine sources in one export. In single-clip mode, selecting several primary sources creates separate outputs.
- **Photos** — edit, combine, convert or compress photos. Crop, flip, adjust exposure and color, apply looks, draw or add text with undo and redo. Arrange two to eight photos side by side, stacked or in a grid with adjustable spacing and background. Filter the 63 shortcuts by image editing, effects, analysis, generators or colors.
- **Photo formats** — export JPEG, PNG, WebP (lossy or lossless), BMP and TIFF. Single PNG and WebP images support transparency. Input support depends on the device decoder. TIFF is export only. Animated images use the first frame. The app saves new still images without copying metadata. Large images may be scaled down to fit memory, with ceilings of 16 MP per single image, 12 MP per collage and 16,383 pixels per side.
- **PDF Editing** — use the PDF Editor for text overlays, highlights, drawing, signatures, shapes and page organization. Save a new PDF. Use Edit PDF Text for changing existing text. Choose from 126 individual PDF editing, conversion, and workflow tools directly from the PDF page. The APK includes its offline assets, fonts, and English and Turkish OCR data.
- **Home** — choose Essentials and rearrange Pinned tools, Frequently used, Recently used and Essentials.
- **Utilities** — choose from 47 tools for text, lists, code and data, numbers and dates, or random generators.
- **Files** — scroll below the storage locations at the top level of **All Files** to compress, extract, split, join, encode, decode or generate files. Tap a file to see tools that accept it.

The 112 utilities formerly on the Pine tab are now part of Utilities, Photos and Files. Search for **Pine** from any tool page to see the full collection. Existing pins, usage rankings and shortcut colors carry over.

Swipe left or right between **Home**, **Video**, **Audio**, **Photos**, **PDF**, **Utilities** and **Files**, or tap a destination in the bottom bar or side rail. Each tool page remembers your position. Search across all 257 distinct tools from any tool page. Each tile opens its editor directly. For media, choose one or more files, then tap **Preview** or **Export**. For joins, hold a filename and drag to reorder. Tap **Advanced controls** for track selection, video filters and tags. Files go to **Downloads/Prism** by default. The Files tab can open, share, rename or remove exports.

Long-press any tool card or a compatible tool in Files to view its explanation and a compact input/output illustration. Tap Open tool to continue.

### Home and foldable layouts

Tap **Edit Home** and drag a dotted handle to move a section or rearrange its tools. Tap a handle for move commands. Open **Edit Essentials** to search the entire catalog, select or remove shortcuts, then tap **Apply** and **Done**. Each tool appears once. Choosing a pinned tool in the picker moves it to Essentials. Pinning it again takes priority. Recently used and Frequently used still update with your activity. **Reset** restores the default layout and automatic Essentials while keeping current pins and usage history.

The first six **Essentials** are Video Editor, Audio Editor, Photo Editor, PDF Editor, Video Converter and Photo Converter. When another group already shows one of these, Home fills its slot with another common tool. Unpinned tools appear under **Recently used** after one visit and qualify for **Frequently used** after two. Long-press a shortcut and choose **Pin to Home**. Rankings and pins stay on your device. The app keeps each tool’s icon color consistent across tabs and accent themes.

Use the category buttons below search in Video, Audio, Photos, PDF and Utilities. Swipe the filter row sideways to see more categories. Switch back to **All** or press Back to clear a filter. Searching across the catalog temporarily hides the filters. Files offers storage and file tool filters at the top level and file type filters inside folders, Recent and Exports.

The grid packs more shortcuts into wider windows. Large screens move navigation to a side rail and let you work with the timeline and editing controls side by side. The photo and PDF editors also rearrange their controls, and the utility editors can show inputs and results together. Choose **Settings → Default controls** for Basic or Advanced. In a media or photo editor, tap the mode above your work to change visible controls while retaining edits.

### Multitrack editing

1. In **Video Editor** or **Audio Editor**, choose one or more files and tap **Open multitrack**. Existing trim ranges on the first source become individual clips. Each selected file starts on its own track.
2. Use **＋ Track** for another video layer or audio track. **＋ Clip** inserts at the playhead, appends on the selected track or reuses a source. Tap the ruler to seek. Pinch to zoom, drag the selected clip to move it, or drag an edge to trim. Use **Split**, **Duplicate**, **Undo** and **Redo** to arrange the edit.
3. The Clip panel adjusts timing, volume, placement and layer size. Advanced adds exact speed, fades, pan, opacity and horizontal and vertical placement. The Track panel offers mute, solo, lock, level, layer ordering and visibility. Detach audio from a video clip to edit the sound independently.
4. Select **Project** to change canvas dimensions or preview duration. The scrub monitor shows layer placement. **Preview** renders effects and sound from the playhead. **Export** renders a single file from the entire timeline. A project can contain up to 16 tracks and 64 clips, with a maximum 24-hour duration. Large or simultaneous 4K clips may exceed device resources. Multitrack composites are SDR.
5. **Save project** stores a named project on this device. It keeps edit decisions and references to the originals. If access changes, use **Project → Sources** to reconnect a file. The saved output is separate from the editable project.

### Appearance and support

Choose System, Light, Dark or AMOLED in Settings. AMOLED uses black backgrounds and dark cards. Select one of ten accent colors or enter a custom six-digit hex color; Prism adapts the accent for readable contrast. PDF tools retain their independent document rendering and use the accent and AMOLED backgrounds where the workspace supports them. The Donate item opens [PlasticBuild on Ko-fi](https://ko-fi.com/plasticbuild) in a browser.

### Archives

Both tools are in **Files → All Files → File tools**. You can also tap an existing file in Files to start with that file. Prism processes archives on your device.

- **Compress files** accepts multiple files and folders. Choose ZIP for WinZip compatibility, 7z for more compression settings, or TAR to bundle files. TAR.GZ, TAR.BZ2, TAR.XZ, TAR.ZST and TAR.LZ4 combine both steps. GZ, BZ2, XZ, ZST and LZ4 accept one file.
- Select a compression level from Fastest through Ultra. ZIP and 7z also support Store and an optional password. The file names remain visible in archives created by Prism. Keep the password somewhere safe.
- **Advanced** can test a completed archive before saving. For 7z, choose LZMA2, LZMA, Deflate or BZip2. With either LZMA method, choose an automatic dictionary or one between 256 KiB and 8 MiB.
- **Extract files** previews the contents and allows individual files, entire folders or everything to be extracted into a new folder. It also reads common RAR and RAR5 archives. RAR is extraction only. Encrypted RAR, split volumes, special file types, links and some uncommon compression methods are unsupported.
- Outputs appear under **Downloads/Prism** or a folder you choose. Use the folder picker to preserve empty directories. Leave Prism open until the task completes and allow space for temporary copies of the inputs and output. Each operation supports up to 20,000 entries and 64 path components. Use Files → Exports for the resulting archive or up to 100 recent outputs per extraction.

### Files and AV1

- **All Files** opens a location browser. Use **Choose file** or **Add folder** for limited access. To browse shared storage directly, tap **Internal storage** and enable Android’s optional **All files access**. It grants broad read and write access to shared storage. Prism opens the selected sources read-only. Other apps’ private data stays out of the browser.
- **Recent** remembers up to 100 files opened or saved in Prism. **Exports** shows saved results, including those from previous releases. Removing a history entry leaves the file on disk. Search matches names in the displayed folder or list.
- Tap a file to search the compatible tools. Prism supplies it to the chosen editor as the first input. Use **Open with…** for another app. Some providers grant temporary access only. Re-select a file if access expires.
- Tap a video and select **Convert to AV1**, or use **Video Converter → Profile → AV1**. Choose MP4, MKV or WebM and optionally enable 10-bit AV1. Software encoding can be slow. Raw OBU streams may have no frame rate or duration, limiting time-based edits.

### PDF editing

The Android host supplies missing JavaScript APIs for PDF.js and connects Markdown export to Android printing. The build keeps the original document pack intact and applies version-checked fixes through `pdf_overlays.py` and the individual import modules. These address pages added to an imported form, stamp annotations, XML data, embedded Pages previews, Markdown printing, bitmap encoding and JSON round trips. For CPDF documents with raw non-UTF-8 data, the JSON file uses a Prism byte-string marker. Import it in Prism to restore the binary data. The original input document remains unchanged.

- WordPerfect and Works import text and basic page breaks. Complex formatting and embedded objects may be omitted. The text importer accepts files up to 16 MiB.
- Legacy Publisher files with supported text frames can be converted locally. Fonts and line wrapping can differ. Other Publisher layouts and older binary Visio files require the full office engine. Use VSDX for Visio on Android.
- The VSDX importer renders vector shapes and text. Check complex geometry, effects and fonts against the original drawing.
- When WebView lacks shared memory, Office imports switch to text mode. DOCX, XLSX, PPTX, ODT, ODS, ODP, ODG and RTF can lose formatting, graphics and complex objects. Older DOC, XLS and PPT need the full office engine.
- On WebViews without shared memory, TIFF export supports uncompressed images and Deflate where available. For larger documents, reduce the DPI or split the input. This mode allows 12 megapixels per page and up to 250 pages, with a strip data budget of 96 MiB for a TIFF or 48 MiB for a ZIP.
- Check for blank pages after EPUB or FB2 conversion. A Pages file may use its embedded PDF preview. Check the full page count.
- Timestamp PDF requires an online authority and is unavailable in the offline workspace. Validate PDF/A conformance separately before archival use.

### How it works

The Rust planner chooses among eligible routes, estimates size, and orders batches. Compatible conversions can copy streams without re-encoding. Straightforward MP4 exports can use Android MediaCodec and OpenGL ES for hardware encoding and scaling. FFmpeg handles complex filters, unsupported combinations and software fallback. Available hardware encoders depend on the device. Look under **Settings → Hardware encoders**.

Prism uses Android's document picker and a foreground service for media exports. Internet access is limited by design to GitHub release checks and downloads; media processing uses local inputs and PDF network requests are blocked. The optional updater checks once per day on foreground entry. Settings → Check for updates also checks manually. Before installation Prism checks the release SHA-256, package name, version and signing certificate. Android asks for permission and confirmation. The document workspace runs inside Android System WebView. Large jobs can require significant free storage for temporary output and source staging.

### Test-build limits

- This release targets the core toolset. Exact parity across all settings, languages, codecs, HDR metadata and device layouts has not been established.
- Previews are short compatibility renders. They do not show the precise compression artifacts of a particular hardware encoder. Target size is an estimate. AV1 uses hardware where available or libaom in software.
- The document pack makes the APK large. Some browser-based PDF tools rely on WebAssembly and WebView support. The PDF host accepts up to 32 input files and 512 MiB per output. Test sensitive edits on copies.
- The 112 integrated utilities have separate memory limits of 12 MiB per file, 24 MiB total, six files and roughly four megapixels per image. The fit option can reduce large photos.
- No performance claims are based on physical Galaxy Z TriFold testing.

### Build on Linux x86-64

Use JDK 21, Python 3, Bash, curl, unzip, OpenSSL, and Rust 1.90.0. Install Rust with rustup. Android build tools, API 36 stubs, Kotlin and dependencies are downloaded with pinned hashes. The build also downloads Ripple Build 84 to extract its matching document bundle and OCR models. It does not install Ripple. Allow several GB for dependencies and intermediate APKs.

```sh
rustup toolchain install 1.90.0 --profile minimal
rustup target add --toolchain 1.90.0 aarch64-linux-android
RUSTUP_TOOLCHAIN=1.90.0 bash assemble.sh
```

The signed APK is written to `out/arm64-v8a/Prism-Utility-0.5.0.apk`. The script creates a local test identity in the ignored `.cache` folder. Keep that identity for your own upgrades. To use your own keystore, set `KEYSTORE` and `PASSFILE` to absolute paths before building. Never commit those files.

### Tests

The **Prism editing and layout checks on Android** workflow builds with a disposable key and runs on an Android 15 emulator. It exercises navigation at two widths, editor handoffs, a saved PDF and AV1 exports with full-frame decoding. Its fixture script is intended only for disposable CI emulators.

With desktop FFmpeg and ffprobe installed, run `bash test.sh` after building. The tests inspect APK content and native binaries, exercise desktop FFmpeg exports, run Pine text and file operations, and validate image operation settings. See [planner tests](native/README.md) for separate JNI checks. Desktop tests do not establish device codec compatibility.

To test the new tabs, install your own build on a compatible Android phone or emulator. Use the same local signing identity to build this separate test APK. The test counts clickable tiles on each page, checks search and Back, and confirms the PDF list restores its position.

```sh
bash tests/pages/build.sh
adb install -r -t out/page-tests/PagesTest.apk
adb shell am instrument -w com.plasticbuild.prism.pages/.PagesTest
```

See [component credits](NOTICE.md) and the [GPLv3 license text](LICENSE).
