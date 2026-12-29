// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;
import org.json.JSONObject;

/** Run with Files open in Download on the disposable emulator from run.sh. */
public final class PhotoCheck {
    private static final String APP = "com.plasticbuild.prism.";
    // The first swatch matches the 100x60 PNG created in run.sh.
    private static final int BLUE = 0xff1982b4, RED = 0xffdb3525, GREEN = 0xff117733;

    public static String run(Instrumentation inst, Activity main) throws Exception {
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File second = File.createTempFile("prism-red-", ".png", downloads);
        try {
            Bitmap red = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888);
            red.eraseColor(RED);
            try (var stream = new FileOutputStream(second)) {
                check(red.compress(Bitmap.CompressFormat.PNG, 100, stream), "Creating the second photo");
            } finally {
                red.recycle();
            }
            Method uri = method(Class.forName(APP + "SharedFiles"), "uri", File.class);
            Uri extra = (Uri) uri.invoke(null, second.getCanonicalFile());
            Uri original = export(inst, main, "Photo Converter", null, 0);
            export(inst, main, "Photo Editor", null, 0);
            export(inst, main, "Combine Photos", extra, 0);
            export(inst, main, "Combine Photos", extra, 1);
            codecs(main, List.of(original, extra));
            return "PASS: Files converted a PNG to JPEG and saved horizontal and vertical photo pairs. "
                    + "Photo Editor rotated, undid, redid, inverted and exported a separate JPEG. "
                    + "Verified grid preview, dimensions, colors, gap and JPEG, PNG, both WebP modes, BMP and TIFF.\n";
        } finally {
            second.delete();
        }
    }

    private static void tap(Instrumentation inst, Activity editor, String label) throws Exception {
        await(inst, label, () -> {
            View button = find(editor.getWindow().getDecorView(), v -> v instanceof TextView text
                    && label.contentEquals(text.getText()) && v.isEnabled() && v.isClickable());
            return button != null && button.performClick();
        });
    }

    private static void preview(Instrumentation inst, Activity editor, int w, int h, int rgb) throws Exception {
        await(inst, "editor preview " + w + "x" + h + " with color " + Integer.toHexString(rgb), () -> {
            ImageView view = (ImageView) field(editor, "preview").get(editor);
            if (!(view.getDrawable() instanceof BitmapDrawable d)) return false;
            Bitmap image = d.getBitmap();
            return image != null && !image.isRecycled() && image.getWidth() == w && image.getHeight() == h
                    && image.getPixel(w / 2, h / 2) == rgb;
        });
    }

    private static Uri export(Instrumentation inst, Activity main, String title, Uri extra, int layout) throws Exception {
        boolean editing = title.equals("Photo Editor");
        FilesTest.tapFile("prism-sample.png");
        Activity editor = FilesTest.pick(title);
        check(editor != null && editor != main && editor.getClass().getName().equals(APP + "PhotoActivity"),
                "Missing photo editor for " + title);
        try {
            Field sources = field(editor, "sources");
            await(inst, "one source from Files", () -> ((List<?>) sources.get(editor)).size() == 1);
            Uri original = (Uri) ((List<?>) sources.get(editor)).get(0);
            if (editing) {
                preview(inst, editor, 100, 60, BLUE);
                tap(inst, editor, "Rotate right");
                preview(inst, editor, 60, 100, BLUE);
                tap(inst, editor, "Undo");
                preview(inst, editor, 100, 60, BLUE);
                tap(inst, editor, "Redo");
                preview(inst, editor, 60, 100, BLUE);
                tap(inst, editor, "Looks");
                tap(inst, editor, "Invert");
                preview(inst, editor, 60, 100, BLUE ^ 0xffffff);
            }
            if (extra != null) {
                Method add = method(editor.getClass(), "addPhotos", List.class);
                Method refresh = method(editor.getClass(), "refresh");
                await(inst, "configure layout " + layout, () -> {
                    add.invoke(editor, List.of(extra));
                    field(editor, "layout").setInt(editor, layout);
                    field(editor, "format").setInt(editor, 1);
                    refresh.invoke(editor);
                    return true;
                });
                await(inst, "both sources", () -> ((List<?>) sources.get(editor)).size() == 2);
            }
            var history = main.getSharedPreferences("prism_exports", Context.MODE_PRIVATE);
            var before = history.getAll().keySet();
            tap(inst, editor, "Save photo");
            long deadline = SystemClock.elapsedRealtime() + 20000;
            while (SystemClock.elapsedRealtime() < deadline) {
                for (var entry : history.getAll().entrySet()) {
                    if (before.contains(entry.getKey())) continue;
                    var meta = new JSONObject((String) entry.getValue());
                    String mime = extra == null ? "image/jpeg" : "image/png";
                    check(mime.equals(meta.getString("mime")), title + " exported wrong MIME " + meta);
                    Uri result = Uri.parse(meta.getString("uri"));
                    check(!result.equals(original) && !result.equals(extra), "Reused source URI");
                    try (var stream = main.getContentResolver().openInputStream(result)) {
                        Bitmap output = BitmapFactory.decodeStream(stream);
                        if (editing) {
                            check(output != null, "Edited JPEG cannot be decoded");
                            try {
                                check(output.getWidth() == 60 && output.getHeight() == 100, "Missing rotation");
                                color(output.getPixel(30, 50), BLUE ^ 0xffffff, 8);
                            } finally {
                                output.recycle();
                            }
                        } else verify(output, extra != null, layout, 0, extra == null ? 8 : 0);
                    }
                    if (editing) {
                        try (var stream = main.getContentResolver().openInputStream(original)) {
                            verify(BitmapFactory.decodeStream(stream), false, 0, 0, 0);
                        }
                    }
                    return original;
                }
                Thread.sleep(100);
            }
            throw new AssertionError("No new " + title + " export for layout " + layout);
        } finally {
            inst.runOnMainSync(editor::finish);
            await(inst, "Files after " + title, () -> main.hasWindowFocus()
                    && find(main.getWindow().getDecorView(), v -> v instanceof EditText e
                    && "Search files".contentEquals(e.getHint())) != null);
        }
    }

    private static void codecs(Context ctx, List<Uri> inputs) throws Exception {
        Class<?> engine = Class.forName(APP + "PhotoEngine");
        Method render = method(engine, "render", Context.class, List.class, int.class, int.class, int.class, int.class);
        Method write = method(engine, "write", Bitmap.class, File.class, int.class, int.class, int.class);
        List<Uri> three = List.of(inputs.get(0), inputs.get(1), inputs.get(1));
        Bitmap grid = (Bitmap) render.invoke(null, ctx, three, 2, 8, GREEN, 104);
        try {
            check(grid.getWidth() == 104 && grid.getHeight() == 64, "Unexpected grid preview size");
            color(grid.getPixel(25, 15), BLUE, 0);
            color(grid.getPixel(79, 15), RED, 0);
            color(grid.getPixel(25, 49), RED, 0);
            color(grid.getPixel(79, 49), GREEN, 0);
            color(grid.getPixel(52, 32), GREEN, 0);
        } finally {
            grid.recycle();
        }
        Bitmap strip = (Bitmap) render.invoke(null, ctx, inputs, 0, 8, GREEN, 0);
        String[] extensions = {"jpg", "png", "webp", "webp", "bmp", "tiff"};
        try {
            for (int format = 0; format < extensions.length; format++) {
                File file = File.createTempFile("photo-codec-", "." + extensions[format], ctx.getCacheDir());
                try {
                    write.invoke(null, strip, file, format, 96, GREEN);
                    byte[] data = Files.readAllBytes(file.toPath());
                    check(data.length > 16, "Empty photo output for " + format);
                    boolean valid = switch (format) {
                        case 0 -> matches(data, 0, 0xff, 0xd8, 0xff);
                        case 1 -> matches(data, 0, 137, 'P', 'N', 'G', 13, 10, 26, 10);
                        case 2, 3 -> webp(data, format == 3);
                        case 4 -> matches(data, 0, 'B', 'M');
                        case 5 -> matches(data, 0, 'I', 'I', 42, 0) || matches(data, 0, 'M', 'M', 0, 42);
                        default -> false;
                    };
                    check(valid, "Wrong signature for photo format " + format);
                    // Android BitmapFactory has no native TIFF decoder.
                    if (format == 5) verifyTiff(data);
                    else verify(BitmapFactory.decodeByteArray(data, 0, data.length),
                            true, 0, 8, format == 0 || format == 2 ? 12 : 0);
                } finally {
                    file.delete();
                }
            }
        } finally {
            strip.recycle();
        }
    }

    /** Check the single, uncompressed RGB strip and follow its TIFF directory pointers. */
    private static void verifyTiff(byte[] data) {
        ByteBuffer b = ByteBuffer.wrap(data).order(data[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        b.position(b.getInt(4));
        int count = b.getShort() & 65535;
        var tags = new HashMap<Integer, Integer>();
        for (int i = 0; i < count; i++) {
            int tag = b.getShort() & 65535;
            int type = b.getShort();
            int n = b.getInt();
            int offset = b.position();
            tags.put(tag, type == 3 && n == 1 ? b.getShort(offset) & 65535 : b.getInt(offset));
            b.position(offset + 4);
        }
        check(b.getInt() == 0, "Unexpected next TIFF directory");
        check(tags.get(256) == 208 && tags.get(257) == 60 && tags.get(259) == 1
                && tags.get(262) == 2 && tags.get(277) == 3, "Invalid TIFF dimensions or type");
        b.position(tags.get(258));
        check(b.getShort() == 8 && b.getShort() == 8 && b.getShort() == 8, "Invalid TIFF bit depths");
        int strip = tags.get(273);
        check(tags.get(279) == 208 * 60 * 3 && strip + tags.get(279) <= data.length, "Incomplete TIFF strip");
        for (int x : new int[]{50, 104, 158}) {
            b.position(strip + (30 * 208 + x) * 3);
            int pixel = Color.rgb(b.get() & 255, b.get() & 255, b.get() & 255);
            color(pixel, x == 50 ? BLUE : x == 104 ? GREEN : RED, 0);
        }
    }

    private static boolean webp(byte[] data, boolean lossless) {
        if (!matches(data, 0, 'R','I','F','F') || !matches(data, 8, 'W','E','B','P')) return false;
        // A VP8X header and color profile can precede the compressed pixels.
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 12; i + 8 <= data.length;) {
            int size = b.getInt(i + 4);
            if (size < 0 || size > data.length - i - 8) return false;
            if (matches(data, i, 'V','P','8',lossless ? 'L' : ' ')) return true;
            i += 8 + size + (size & 1);
        }
        return false;
    }

    private static boolean matches(byte[] data, int offset, int... bytes) {
        for (int value : bytes) if ((data[offset++] & 255) != value) return false;
        return true;
    }

    private static void verify(Bitmap image, boolean pair, int layout, int gap, int tolerance) {
        check(image != null, "Failed to decode exported image");
        try {
            int width = pair && layout == 0 ? 200 + gap : 100;
            int height = pair && layout == 1 ? 120 + gap : 60;
            check(image.getWidth() == width && image.getHeight() == height,
                    "Expected " + width + "x" + height + ", got " + image.getWidth() + "x" + image.getHeight());
            color(image.getPixel(50, 30), BLUE, tolerance);
            if (pair) color(image.getPixel(width - 50, height - 30), RED, tolerance);
            if (gap > 0) color(image.getPixel(width / 2, height / 2), GREEN, tolerance);
        } finally {
            image.recycle();
        }
    }

    private static void color(int actual, int expected, int tolerance) {
        check(Color.alpha(actual) == 255 && Math.abs(Color.red(actual) - Color.red(expected)) <= tolerance
                && Math.abs(Color.green(actual) - Color.green(expected)) <= tolerance
                && Math.abs(Color.blue(actual) - Color.blue(expected)) <= tolerance,
                "Expected color " + Integer.toHexString(expected) + ", got " + Integer.toHexString(actual));
    }

    private static Method method(Class<?> type, String name, Class<?>... params) throws Exception {
        Method m = type.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    private static Field field(Activity editor, String name) throws Exception {
        Field f = editor.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static View find(View v, Predicate<View> test) {
        if (!v.isShown()) return null;
        if (test.test(v)) return v;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View result = find(group.getChildAt(i), test);
            if (result != null) return result;
        }
        return null;
    }

    private static void await(Instrumentation inst, String label, java.util.concurrent.Callable<Boolean> ready)
            throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (SystemClock.elapsedRealtime() < deadline) {
            var task = new FutureTask<>(ready);
            inst.runOnMainSync(task);
            if (task.get()) return;
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out waiting for " + label);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
