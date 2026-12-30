package com.plasticbuild.prism;

import android.graphics.SurfaceTexture;
import android.media.*;
import android.opengl.*;
import android.os.*;
import android.view.Surface;

import java.io.IOException;
import java.nio.*;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

import static android.media.MediaFormat.*;
import static android.media.MediaCodecInfo.CodecProfileLevel.*;
import static android.media.MediaCodec.*;
import static android.opengl.GLES20.*;
import static android.opengl.EGL14.*;

/** Offline SDR transcode. The decoder renders to an external texture. EGL scales
 * the texture to the encoder surface without reading frames back to the CPU. */
public final class Hardware {
    private Hardware() {}

    private static String mime(String c) {
        if ("h264".equals(c)) return MIMETYPE_VIDEO_AVC;
        if ("hevc".equals(c)) return MIMETYPE_VIDEO_HEVC;
        if ("av1".equals(c) && Build.VERSION.SDK_INT >= 34) return MIMETYPE_VIDEO_AV1;
        return null;
    }

    private static MediaCodecInfo find(String c, int w, int h, int fps, int kbps) {
        String m = mime(c);
        if (m == null) return null;
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!info.isEncoder() || info.isAlias() || !info.isHardwareAccelerated()) continue;
            try {
                MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(m);
                MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
                if (video == null) continue;
                if (w > 0 && h > 0 && !video.areSizeAndRateSupported(w, h, fps > 0 ? fps : 30)) continue;
                if (kbps > 0 && !video.getBitrateRange().contains(kbps * 1000)) continue;
                for (int color : caps.colorFormats)
                    if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) return info;
            } catch (RuntimeException ignored) {
                // No support for this MIME on this encoder.
            }
        }
        return null;
    }

    public static boolean available(String codec, int width, int height, int fps) {
        if (width <= 0 || height <= 0 || (width & 1) != 0 || (height & 1) != 0) return false;
        try { return find(codec, width, height, fps, 0) != null; }
        catch (RuntimeException ex) { return false; }
    }

    public static String summary() {
        ArrayList<String> names = new ArrayList<>();
        String[] codecs = {"h264", "hevc", "av1"};
        String[] labels = {"H.264", "HEVC", "AV1"};
        for (int i = 0; i < codecs.length; i++) {
            MediaCodecInfo info = null;
            try { info = find(codecs[i], 0, 0, 0, 0); } catch (RuntimeException ignored) {}
            names.add(labels[i] + "  ·  " + (info == null ? "Software only" : info.getName()));
        }
        return String.join("\n", names);
    }

    private static void check(BooleanSupplier cancel) {
        if (cancel.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static void release(Runnable action) {
        try { action.run(); } catch (RuntimeException ignored) {}
    }

    private static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }

    private static MediaFormat select(MediaExtractor x, String path, String type) throws IOException {
        // FFprobe can expose an already-open document via /proc/self/fd/N.
        // Open that path in this process and hand the extractor a duplicated fd.
        try (java.io.FileInputStream stream = new java.io.FileInputStream(path)) {
            x.setDataSource(stream.getFD());
        }
        for (int i = 0; i < x.getTrackCount(); i++) {
            MediaFormat f = x.getTrackFormat(i);
            if (f.getString(KEY_MIME, "").startsWith(type)) {
                x.selectTrack(i);
                return f;
            }
        }
        return null;
    }

    private static boolean hasStaticHdr(MediaFormat input) {
        if (!input.containsKey(KEY_HDR_STATIC_INFO)) return false;
        // Samsung's AVC decoder emits a zero-filled CTA-861.3 block even for SDR.
        if (!MIMETYPE_VIDEO_RAW.equals(input.getString(KEY_MIME, "")) ||
                input.getInteger(KEY_COLOR_TRANSFER, 0) != COLOR_TRANSFER_SDR_VIDEO) return true;
        ByteBuffer info = input.getByteBuffer(KEY_HDR_STATIC_INFO);
        if (info == null || info.remaining() != 25) return true;
        for (int i = info.position(); i < info.limit(); i++) if (info.get(i) != 0) return true;
        return false;
    }

    private static void requireSdr(MediaFormat input) throws IOException {
        int transfer = input.getInteger(KEY_COLOR_TRANSFER, 0);
        int profile = input.getInteger(KEY_PROFILE, 0);
        String type = input.getString(KEY_MIME, "");
        require(!(MIMETYPE_VIDEO_HEVC.equals(type) && profile != 0 && profile != HEVCProfileMain)
                && !(MIMETYPE_VIDEO_AV1.equals(type) && profile != 0 && profile != AV1ProfileMain8)
                && !(MIMETYPE_VIDEO_VP9.equals(type) && profile >= VP9Profile2)
                && !(MIMETYPE_VIDEO_AVC.equals(type) && (profile == AVCProfileHigh10 || profile == AVCProfileHigh422 || profile == AVCProfileHigh444))
                && !MIMETYPE_VIDEO_DOLBY_VISION.equals(type), "Use software processing for high-bit-depth video");
        require(transfer != COLOR_TRANSFER_HLG && transfer != COLOR_TRANSFER_ST2084 &&
                input.getInteger(KEY_COLOR_STANDARD, 0) != COLOR_STANDARD_BT2020 &&
                !hasStaticHdr(input) && !input.containsKey(KEY_HDR10_PLUS_INFO),
                "Use software processing for HDR or wide color");
    }

    public static void run(String in, String out, String codec, int width, int height,
                           int fps, int kbps, boolean mute, BooleanSupplier cancel,
                           DoubleConsumer progress) throws Exception {
        check(cancel);
        require(width > 0 && height > 0 && kbps > 0 && kbps < 2000000, "Invalid output dimensions or bitrate");
        MediaCodecInfo hw = find(codec, width, height, fps, kbps);
        require(hw != null, "No hardware encoder for the selected size, frame rate and bitrate");
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        MediaCodec enc = null;
        Surface window = null;
        MediaMuxer mux = null;
        Thread renderer = null;
        AtomicBoolean halted = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicLong active = new AtomicLong(SystemClock.elapsedRealtime());
        try {
            MediaFormat input = select(video, in, "video/");
            require(input != null, "Video stream not found");
            requireSdr(input);
            // MediaCodec applies KEY_ROTATION to its output surface. Our OES sampler
            // uses the surface transform, so encode with final display dimensions.
            require(input.getInteger(KEY_ROTATION, 0) % 90 == 0, "Nonstandard source rotation");
            require(input.getInteger(KEY_PIXEL_ASPECT_RATIO_WIDTH,1) == input.getInteger(KEY_PIXEL_ASPECT_RATIO_HEIGHT,1),
                    "Use software processing for non-square pixels");
            long duration = input.getLong(KEY_DURATION, 0);
            require(duration > 0, "Video duration unavailable");
            MediaFormat a = mute ? null : select(audio, in, "audio/");
            require(a == null || MIMETYPE_AUDIO_AAC.equals(a.getString(KEY_MIME)), "Use software processing for non-AAC audio");
            long origin = Math.max(0L, video.getSampleTime());
            if (a != null && audio.getSampleTime() >= 0) origin = Math.min(origin, audio.getSampleTime());

            MediaFormat fmt = MediaFormat.createVideoFormat(mime(codec), width, height);
            fmt.setInteger(KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            // This EGL pipeline is 8-bit SDR. Request AV1 Main 8 explicitly.
            // A vendor encoder that cannot honor it falls back to software.
            if ("av1".equals(codec)) fmt.setInteger(KEY_PROFILE, AV1ProfileMain8);
            fmt.setInteger(KEY_BIT_RATE, kbps * 1000);
            fmt.setInteger(KEY_FRAME_RATE, fps > 0 ? fps : 30);
            fmt.setInteger(KEY_I_FRAME_INTERVAL, 2);
            fmt.setInteger(KEY_MAX_B_FRAMES, 0);
            for (String key : new String[]{KEY_COLOR_STANDARD, KEY_COLOR_TRANSFER, KEY_COLOR_RANGE}) {
                if (input.getInteger(key, 0) > 0) fmt.setInteger(key, input.getInteger(key));
            }
            enc = MediaCodec.createByCodecName(hw.getName());
            enc.configure(fmt, null, null, CONFIGURE_FLAG_ENCODE);
            window = enc.createInputSurface();
            enc.start();
            mux = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int audioTrack = a == null ? -1 : mux.addTrack(a);
            int videoTrack = -1;
            ByteBuffer audioBytes = a == null ? null : ByteBuffer.allocateDirect(256 * 1024);
            BufferInfo ab = new BufferInfo();
            BufferInfo b = new BufferInfo();
            AtomicLong rendered = new AtomicLong();
            final Surface surface = window;
            final long base = origin;
            // Drain on the worker while EGL renders. This keeps swapBuffers from
            // deadlocking with a full output queue on devices with small buffers.
            renderer = new Thread(() -> {
                try {
                    render(video, input, surface, width, height, base, rendered, active,
                            () -> halted.get() || cancel.getAsBoolean());
                } catch (Throwable ex) {
                    failure.set(ex);
                } finally {
                    release(video::release);
                }
            }, "Prism-GL");
            renderer.setDaemon(true);
            renderer.start();
            boolean signaled = false;
            long frames = 0;
            long last = -1;
            long lastAudio = -1;
            while (true) {
                check(cancel);
                if (failure.get() != null) throw new IOException("Hardware decoder or OpenGL failed", failure.get());
                if (!renderer.isAlive() && !signaled) {
                    if (failure.get() != null) throw new IOException("Frame rendering failed", failure.get());
                    enc.signalEndOfInputStream();
                    signaled = true;
                }
                require(SystemClock.elapsedRealtime() - active.get() < 15000, "Hardware pipeline stalled");
                int index = enc.dequeueOutputBuffer(b, 10000);
                if (index == INFO_OUTPUT_FORMAT_CHANGED) {
                    require(videoTrack < 0, "Encoder changed format mid-stream");
                    MediaFormat encoded = enc.getOutputFormat();
                    require(mime(codec).equals(encoded.getString(KEY_MIME)), "Unexpected output codec");
                    if ("av1".equals(codec)) requireSdr(encoded);
                    videoTrack = mux.addTrack(encoded);
                    mux.start();
                    continue;
                }
                if (index < 0) continue;
                active.set(SystemClock.elapsedRealtime());
                boolean end = (b.flags & BUFFER_FLAG_END_OF_STREAM) != 0;
                if (b.size > 0 && (b.flags & BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    require(videoTrack >= 0 && b.presentationTimeUs > last, "Invalid output timestamps");
                    ByteBuffer data = enc.getOutputBuffer(index);
                    require(data != null, "No encoded bytes");
                    data.position(b.offset);
                    data.limit(b.offset + b.size);
                    mux.writeSampleData(videoTrack, data, b);
                    frames++;
                    last = b.presentationTimeUs;
                    progress.accept(Math.min(0.995, (double)last / duration));
                }
                enc.releaseOutputBuffer(index, false);
                // Interleave compressed AAC packets without re-encoding.
                while (audioTrack >= 0 && videoTrack >= 0 && audio.getSampleTrackIndex() >= 0 &&
                        (end || audio.getSampleTime() - base <= last)) {
                    check(cancel);
                    long pts = audio.getSampleTime() - base;
                    if (pts >= 0 && pts > lastAudio) {
                        require(audio.getSampleSize() <= audioBytes.capacity() &&
                                (audio.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) == 0, "Unsupported audio packet");
                        audioBytes.clear();
                        int size = audio.readSampleData(audioBytes, 0);
                        require(size > 0, "Empty audio packet");
                        ab.set(0, size, pts, BUFFER_FLAG_KEY_FRAME);
                        mux.writeSampleData(audioTrack, audioBytes, ab);
                        lastAudio = pts;
                    }
                    audio.advance();
                }
                if (end) break;
            }
            require(frames > 0 && frames == rendered.get(), "Encoder dropped frames");
            require(a == null || lastAudio >= 0, "Missing audio output");
            mux.stop();
            progress.accept(1.0);
        } finally {
            halted.set(true);
            if (renderer != null) renderer.interrupt();
            if (enc != null) release(enc::release);
            if (window != null) release(window::release);
            if (renderer == null) release(video::release);
            release(audio::release);
            if (mux != null) release(mux::release);
            if (renderer != null && renderer.isAlive()) {
                try { renderer.join(1500); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
        }
    }

    private static void render(MediaExtractor video, MediaFormat input, Surface window, int width, int height,
                               long base, AtomicLong frames, AtomicLong active, BooleanSupplier cancel) throws Exception {
        MediaCodec dec = null;
        try (Blitter gl = new Blitter()) {
            gl.init(window, width, height);
            try {
                input.setInteger(KEY_ALLOW_FRAME_DROP, 0);
                dec = MediaCodec.createDecoderByType(input.getString(KEY_MIME));
                dec.configure(input, gl.source, null, 0);
                dec.start();
                BufferInfo picture = new BufferInfo();
                boolean exhausted = false;
                long last = -1;
                while (true) {
                    check(cancel);
                    if (!exhausted) {
                        int index = dec.dequeueInputBuffer(0);
                        if (index >= 0) {
                            ByteBuffer data = dec.getInputBuffer(index);
                            require(data != null, "No decoder input buffer");
                            int n = video.readSampleData(data, 0);
                            if (n < 0) {
                                dec.queueInputBuffer(index, 0, 0, 0, BUFFER_FLAG_END_OF_STREAM);
                                exhausted = true;
                            } else {
                                require((video.getSampleFlags() & (MediaExtractor.SAMPLE_FLAG_ENCRYPTED |
                                        MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)) == 0, "Unsupported input packet");
                                dec.queueInputBuffer(index, 0, n, video.getSampleTime(), 0);
                                video.advance();
                            }
                        }
                    }
                    int output = dec.dequeueOutputBuffer(picture, 2500);
                    if (output == INFO_OUTPUT_FORMAT_CHANGED) requireSdr(dec.getOutputFormat());
                    if (output < 0) continue;
                    boolean display = picture.size > 0 && (picture.flags & BUFFER_FLAG_CODEC_CONFIG) == 0;
                    dec.releaseOutputBuffer(output, display);
                    if (display) {
                        long pts = Math.max(last + 1, picture.presentationTimeUs - base);
                        gl.draw(pts, cancel);
                        last = pts;
                        frames.incrementAndGet();
                        active.set(SystemClock.elapsedRealtime());
                    }
                    if ((picture.flags & BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            } finally {
                if (dec != null) release(dec::release);
            }
        }
    }

    private static final class Blitter implements AutoCloseable {
        private static final int OES = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        private static final int EGL_RECORDABLE_ANDROID = 0x3142;
        private EGLDisplay display = EGL_NO_DISPLAY;
        private EGLContext context = EGL_NO_CONTEXT;
        private EGLSurface target = EGL_NO_SURFACE;
        private SurfaceTexture texture;
        private Surface source;
        private HandlerThread callback;
        private final Semaphore ready = new Semaphore(0);
        private final float[] matrix = new float[16];
        private final FloatBuffer strip = ByteBuffer.allocateDirect(8 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        private int matrixLocation;

        void init(Surface window, int w, int h) throws IOException {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
            require(display != EGL_NO_DISPLAY && eglInitialize(display, new int[1], 0, new int[1], 0), "Cannot initialize EGL");
            int[] config = {
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1, EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            require(eglChooseConfig(display, config, 0, configs, 0, 1, count, 0) && count[0] > 0,
                    "No recordable EGL surface");
            context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
                    new int[]{EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE}, 0);
            require(context != EGL_NO_CONTEXT, "Cannot create EGL context");
            target = eglCreateWindowSurface(display, configs[0], window, new int[]{EGL_NONE}, 0);
            require(target != EGL_NO_SURFACE && eglMakeCurrent(display, target, target, context),
                    "Cannot bind EGL encoder surface");
            int program = glCreateProgram();
            attach(program, GL_VERTEX_SHADER,
                    "attribute vec2 p; uniform mat4 m; varying vec2 uv; void main(){"
                    + "gl_Position=vec4(p,0.,1.); uv=(m*vec4((p+1.)*.5,0.,1.)).xy;}");
            attach(program, GL_FRAGMENT_SHADER,
                    "#extension GL_OES_EGL_image_external : require\n"
                    + "precision highp float; uniform samplerExternalOES image; varying vec2 uv;"
                    + "void main(){gl_FragColor=texture2D(image,uv);}");
            glLinkProgram(program);
            int[] status = new int[1];
            glGetProgramiv(program, GL_LINK_STATUS, status, 0);
            require(status[0] == GL_TRUE, "EGL program failed to link");
            glUseProgram(program);
            matrixLocation = glGetUniformLocation(program, "m");
            glUniform1i(glGetUniformLocation(program, "image"), 0);
            int pos = glGetAttribLocation(program, "p");
            strip.put(new float[]{-1,-1, 1,-1, -1,1, 1,1});
            strip.rewind();
            glEnableVertexAttribArray(pos);
            glVertexAttribPointer(pos, 2, GL_FLOAT, false, 0, strip);
            glViewport(0, 0, w, h);
            int[] names = new int[1];
            glGenTextures(1, names, 0);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(OES, names[0]);
            glTexParameteri(OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            require(glGetError() == GL_NO_ERROR, "OpenGL setup failed");
            texture = new SurfaceTexture(names[0]);
            callback = new HandlerThread("Prism-frames");
            callback.start();
            texture.setOnFrameAvailableListener(s -> ready.release(), new Handler(callback.getLooper()));
            source = new Surface(texture);
        }

        private void attach(int program, int type, String code) throws IOException {
            int shader = glCreateShader(type);
            glShaderSource(shader, code);
            glCompileShader(shader);
            int[] status = new int[1];
            glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0);
            require(status[0] == GL_TRUE, "OpenGL shader failed to compile");
            glAttachShader(program, shader);
            glDeleteShader(shader);
        }

        void draw(long ptsUs, BooleanSupplier cancel) throws Exception {
            long until = SystemClock.elapsedRealtime() + 5000;
            while (!ready.tryAcquire(50, TimeUnit.MILLISECONDS)) {
                check(cancel);
                require(SystemClock.elapsedRealtime() < until, "Timed out waiting for decoded frame");
            }
            texture.updateTexImage();
            texture.getTransformMatrix(matrix);
            glUniformMatrix4fv(matrixLocation, 1, false, matrix, 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            require(glGetError() == GL_NO_ERROR && EGLExt.eglPresentationTimeANDROID(display, target, ptsUs * 1000L)
                    && eglSwapBuffers(display, target), "Could not submit frame to encoder");
        }

        @Override public void close() {
            if (source != null) release(source::release);
            if (texture != null) release(texture::release);
            if (callback != null) callback.quitSafely();
            if (display != EGL_NO_DISPLAY) {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                if (target != EGL_NO_SURFACE) eglDestroySurface(display, target);
                if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
                eglReleaseThread();
                eglTerminate(display);
            }
        }
    }
}
