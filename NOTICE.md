# Components and credits

Prism Utility includes adaptations of PlasticBuild's [Ripple AI Build 84](https://github.com/PlasticBuild/Ripple-AI/tree/a130f78aac68bfcbf592f8538563738643c223a5) utility code. The Kotlin utility files retain GPL-3.0 notices. Prism replaces the assistant interface with direct tool selection, a file picker, previews, and local export. This repository includes the GPLv3 text.

The build imports the document workspace from the matching public Ripple APK. It retains the bundled notices, application licenses, fonts and runtime licenses under `assets/offline-pdf/notices`. See [BentoPDF](https://github.com/alam00000/bentopdf), [VERT](https://github.com/VERT-sh/VERT), and [Ripple's source and notices](https://github.com/PlasticBuild/Ripple-AI). It also imports English and Turkish OCR data. Prism supplies its own Android WebView host, file chooser and download interface.

The media engine uses [FFmpegKit Maintained](https://github.com/ffmpegkit-maintained/ffmpeg) 8.1.9 full GPL, [FFmpeg](https://ffmpeg.org/), x264, x265, libaom and other encoders. Component notices are included in the Android raw resources of the FFmpegKit package. The build uses Smart Exception Java 0.2.1. Kotlin, Gson and ZXing Core are Apache-2.0 projects. See [Kotlin](https://github.com/JetBrains/kotlin), [Gson](https://github.com/google/gson) and [ZXing](https://github.com/zxing/zxing).

All third-party components retain their respective licenses. The source checkout does not include third-party binary packages, commercial app assets or a private signing identity.
