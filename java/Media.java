package com.plasticbuild.prism;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.system.Os;
import android.system.OsConstants;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.MediaInformation;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;

/**
 * A local source and its stream metadata. Open off the main thread. The consumer
 * must keep this object open until every FFmpeg/MediaCodec reader has finished.
 */
final class Media implements AutoCloseable {
    final Commands.Input input = new Commands.Input();
    String name, info;
    long size;
    String[] audioTracks = {}, subTracks = {};
    int audioKbps, videoKbps;
    private ParcelFileDescriptor descriptor;
    private File staged;

    private Media() {
        input.acodec = input.vcodec = input.primaries = input.transfer = input.space = "";
    }

    private static String query(Context c, Uri u, String key) {
        if (!"content".equals(u.getScheme())) return null;
        try (Cursor cursor = c.getContentResolver().query(u, new String[]{key}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(key);
                if (column >= 0 && !cursor.isNull(column)) return cursor.getString(column);
            }
        } catch (RuntimeException ignored) {
            // Not all DocumentsProviders support metadata lookups.
        }
        return null;
    }

    static String name(Context c, Uri u) {
        String value = query(c, u, OpenableColumns.DISPLAY_NAME);
        if (value == null || value.trim().isEmpty()) value = u.getLastPathSegment();
        if (value == null || value.trim().isEmpty()) return "Media";
        return value.replaceAll("[\\p{Cntrl}/\\\\]", "_");
    }

    static long size(Context c, Uri u) {
        if ("file".equals(u.getScheme()) && u.getPath() != null) {
            File file = new File(u.getPath());
            return file.isFile() ? file.length() : -1;
        }
        try { return Long.parseLong(query(c,u,OpenableColumns.SIZE)); }
        catch (NumberFormatException ignored) { return -1; }
    }

    static Media open(Context c, Uri uri, File work) throws Exception {
        Media m = new Media();
        boolean ok = false;
        try {
            m.name = name(c,uri);
            m.size = size(c,uri);
            int dot = m.name.lastIndexOf('.');
            String suffix = dot > 0 ? m.name.substring(dot).toLowerCase(Locale.ROOT) : "";
            if (!suffix.matches("\\.[a-z0-9]{1,10}")) suffix = ".bin";
            try {
                m.descriptor = c.getContentResolver().openFileDescriptor(uri, "r");
            } catch (FileNotFoundException ignored) {
                // An asset which is only a slice of a file can still be opened as a stream.
            }
            if (m.descriptor != null) {
                if (m.size < 0) m.size = m.descriptor.getStatSize();
                String path = "/proc/self/fd/" + m.descriptor.getFd();
                try {
                    Os.lseek(m.descriptor.getFileDescriptor(), 0, OsConstants.SEEK_CUR);
                    // Some providers grant FD access but disallow reopening via procfs.
                    try (FileInputStream ignored = new FileInputStream(path)) {
                        m.input.path = path;
                    }
                } catch (Exception ignored) {
                    // Pipe or inaccessible procfs link. Copy from the existing descriptor once.
                }
            }
            // Some subtitle demuxers rely on the extension, which procfs cannot supply.
            if (m.input.path == null || suffix.matches("\\.(srt|ass|ssa|vtt|sub|ttml|lrc|smi)")) {
                m.stage(c,uri,work,suffix);
            }
            if (m.size == 0) throw new IOException("The selected file is empty");
            JSONObject probe = probe(m.input.path);
            if (probe == null && m.staged == null && !suffix.equals(".bin")) {
                // An extension may be essential for format detection even on regular files.
                m.stage(c,uri,work,suffix);
                probe = probe(m.input.path);
            }
            if (probe != null) m.describe(probe);
            else m.info = m.name + "\nStream details unavailable";
            ok = true;
            return m;
        } finally {
            if (!ok) m.close();
        }
    }

    private static JSONObject probe(String path) {
        try {
            MediaInformation details = FFprobeKit.getMediaInformationFromCommand("-v error -hide_banner -print_format json -show_format -show_streams -show_chapters -protocol_whitelist file,pipe,crypto,data,concat,subfile,saf -i \"" + path + "\"").getMediaInformation();
            return details == null ? null : details.getAllProperties();
        } catch (RuntimeException ignored) {
            // Attachments such as stand-alone subtitle files can lack media metadata.
            return null;
        }
    }

    private void stage(Context c, Uri uri, File work, String suffix) throws IOException {
        if (!work.isDirectory() && !work.mkdirs() && !work.isDirectory())
            throw new IOException("Cannot create the temporary media folder");
        if (size > 0 && work.getUsableSpace() < size)
            throw new IOException("Not enough local storage to open " + name);
        staged = File.createTempFile("source-",suffix,work);
        try (InputStream in = descriptor != null ?
                new ParcelFileDescriptor.AutoCloseInputStream(descriptor) :
                c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(staged)) {
            if (in == null) throw new IOException("Cannot open " + name);
            byte[] buf = new byte[256 * 1024];
            for (int n; (n = in.read(buf)) >= 0;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (n > 0) out.write(buf, 0, n);
            }
        }
        descriptor = null;
        size = staged.length();
        input.path = staged.getAbsolutePath();
    }

    private static double number(String value) {
        try {
            String[] parts = value.split("/",2);
            double n = Double.parseDouble(parts[0]);
            if (parts.length == 2) n /= Double.parseDouble(parts[1]);
            if (Double.isFinite(n) && n > 0) return n;
        } catch (NumberFormatException ignored) { }
        return 0;
    }
    private static String field(JSONObject o, String key) {
        if (o == null || o.isNull(key)) return "";
        String v = o.optString(key,"").replaceAll("[\\p{Cntrl}]+"," ").trim();
        if (v.equalsIgnoreCase("unknown") || v.equalsIgnoreCase("N/A")) return "";
        return v.length() > 120 ? v.substring(0,120) + "…" : v;
    }
    private static String join(String... parts) {
        StringJoiner j = new StringJoiner("  ·  ");
        for (String s : parts) if (!s.isEmpty()) j.add(s);
        return j.toString();
    }
    private static String kbps(int n) { return n > 0 ? n+" kb/s" : ""; }
    private static int rotation(JSONObject s) {
        JSONObject tags = s.optJSONObject("tags");
        int angle = tags == null ? 0 : tags.optInt("rotate",0);
        JSONArray extras = s.optJSONArray("side_data_list");
        if (extras != null) for (int i=0; i<extras.length(); i++) {
            JSONObject side = extras.optJSONObject(i);
            if (side != null && side.has("rotation")) {
                angle = -side.optInt("rotation",0); // FFprobe display matrix is counterclockwise.
                break;
            }
        }
        return Math.floorMod(angle,360);
    }

    /** Width and height are display dimensions after FFmpeg's default autorotation. */
    private static boolean hdrTransfer(String transfer) {
        return "arib-std-b67".equals(transfer) || "smpte2084".equals(transfer);
    }

    // Some Samsung clips carry SDR container tags but PQ in the HEVC frames.
    private static JSONObject frameColor(String path,JSONObject stream) {
        if (path==null || !"hevc".equals(field(stream,"codec_name")) ||
            !field(stream,"pix_fmt").contains("10") || hdrTransfer(field(stream,"color_transfer"))) return stream;
        try {
            var session=FFprobeKit.executeWithArguments(new String[]{"-v","error","-protocol_whitelist",
                "file,pipe,crypto,data,concat,subfile,saf","-select_streams","V:0","-read_intervals","%+#4",
                "-show_frames","-show_entries","frame=color_transfer,color_primaries,color_space",
                "-of","json","-i",path});
            JSONArray frames=new JSONObject(session.getOutput()).optJSONArray("frames");
            if (frames!=null) for (int i=0;i<frames.length();i++) {
                JSONObject frame=frames.optJSONObject(i);
                if (frame!=null && hdrTransfer(field(frame,"color_transfer"))) return frame;
            }
        } catch (Exception ignored) {}
        return stream;
    }

    void describe(JSONObject data) {
        JSONObject format = data.optJSONObject("format");
        JSONArray streams = data.optJSONArray("streams");
        int totalRate = 0;
        if (format != null) {
            if (size < 0) size = format.optLong("size",-1);
            totalRate = (int)(number(field(format,"bit_rate")) / 1000);
            input.duration = number(field(format,"duration"));
        }
        ArrayList<String> audio = new ArrayList<>(), subs = new ArrayList<>();
        ArrayList<String> rows = new ArrayList<>();
        double longest = 0;
        int sumAudio = 0;
        for (int i=0; streams != null && i<streams.length(); i++) {
            JSONObject s = streams.optJSONObject(i);
            if (s == null) continue;
            JSONObject tags = s.optJSONObject("tags");
            String kind = field(s,"codec_type"), codec = field(s,"codec_name");
            String lang = field(tags,"language");
            if (lang.equals("und")) lang = "";
            String title = field(tags,"title");
            int rate = (int)(number(field(s,"bit_rate")) / 1000);
            String label = join(codec.toUpperCase(Locale.ROOT), lang, title);
            if ("video".equals(kind)) {
                JSONObject d = s.optJSONObject("disposition");
                if (d != null && (d.optInt("attached_pic") != 0 || d.optInt("timed_thumbnails") != 0)) continue;
                int w = s.optInt("width"), h = s.optInt("height"), rot = rotation(s);
                if (rot % 180 == 90) { int swap = w; w = h; h = swap; }
                double fps = number(field(s,"avg_frame_rate"));
                if (fps <= 0) fps = number(field(s,"r_frame_rate"));
                JSONObject color = input.width==0 ? frameColor(input.path,s) : s;
                String transfer = field(color,"color_transfer"), primaries = field(color,"color_primaries");
                boolean hdr = hdrTransfer(transfer);
                if (input.width == 0) {
                    input.width = w; input.height = h; input.rotation = rot; input.vcodec = codec;
                    input.fps = fps; input.hdr = hdr; input.transfer = transfer;
                    input.primaries = primaries; input.space = field(color,"color_space");
                    videoKbps = rate;
                }
                String frameRate = fps > 0 ? String.format(Locale.US,"%.2f fps",fps) : "";
                rows.add("Video  ·  " + join(label,field(s,"profile"),w+" × "+h,frameRate,
                    field(s,"pix_fmt"),hdr?"HDR":"",transfer,primaries,kbps(rate),rot == 0?"":rot+"°"));
            } else if ("audio".equals(kind)) {
                if (!input.hasAudio) {
                    input.acodec = codec;
                    audioKbps = rate;
                    input.hasAudio = true;
                }
                sumAudio += rate;
                String layout = field(s,"channel_layout");
                if (layout.isEmpty() && s.optInt("channels")>0) layout=s.optInt("channels")+" ch";
                String hz = field(s,"sample_rate");
                String track = join(label,layout,hz.isEmpty()?"":hz+" Hz",field(s,"sample_fmt"),kbps(rate));
                audio.add(track);
                rows.add("Audio "+audio.size()+"  ·  "+track);
            } else if ("subtitle".equals(kind)) {
                subs.add(label);
                rows.add("Subtitle "+subs.size()+"  ·  "+label);
            }
            if (kind.equals("video") || kind.equals("audio"))
                longest = Math.max(longest, number(field(s,"duration")));
        }
        if (input.duration == 0) input.duration = longest;
        if (totalRate == 0 && size > 0 && input.duration > 0) totalRate = (int)(size*0.008/input.duration);
        if (input.width>0 && videoKbps==0) videoKbps=Math.max(0,totalRate-sumAudio);
        if (input.width==0 && input.hasAudio && audioKbps==0) audioKbps=totalRate;
        audioTracks = audio.toArray(new String[0]);
        subTracks = subs.toArray(new String[0]);
        long millis = Math.round(input.duration*1000), sec = millis/1000;
        String time = input.duration>0 ? String.format(Locale.US,"%d:%02d:%02d.%03d",sec/3600,
            sec/60%60,sec%60,millis%1000) : "";
        String length = size>0 ? String.format(Locale.US,"%.2f MiB",size/1048576d) : "";
        rows.add(0,join(field(format,"format_name"),time,length,kbps(totalRate)));
        JSONObject tags = format == null ? null : format.optJSONObject("tags");
        for (String key : new String[]{"title","artist","album","genre","date","comment","creation_time","encoder"}) {
            String v = field(tags,key);
            if (!v.isEmpty()) rows.add(Character.toUpperCase(key.charAt(0))+key.substring(1).replace('_',' ')+"  ·  "+v);
        }
        info = name+"\n"+String.join("\n",rows);
    }

    @Override public void close() {
        if (descriptor != null) {
            try { descriptor.close(); } catch (IOException ignored) {}
            descriptor = null;
        }
        if (staged != null) {
            staged.delete();
            staged = null;
        }
    }
}
