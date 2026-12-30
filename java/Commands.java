package com.plasticbuild.prism;

import java.util.*;

/** FFmpeg argument planner. Paths and tags are never interpreted by a shell. */
public final class Commands {
    public static final class Input {
        public String path, vcodec, acodec;
        public int width, height, rotation;
        public double duration, fps;
        public String transfer, primaries, space;
        public boolean hasAudio, hdr;
    }

    public static String[] build(String tool, List<Input> inputs, Map<String,String> opts, String out) {
        return build(tool,inputs,opts,out,null);
    }

    static String[] build(String tool,List<Input> inputs,Map<String,String> opts,String out,Tracks project) {
        if (inputs.isEmpty()) throw bad("Choose a source file");
        return new Commands().plan(tool,inputs,opts,out,project);
    }
    private final List<String> args = new ArrayList<>();
    private final List<String> graph = new ArrayList<>();
    private Map<String,String> p;
    private String format;
    private boolean preview;
    private void add(String... a) { Collections.addAll(args, a); }
    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }
    private static boolean in(String value, String... opts) {
        for (String v : opts) if (v.equals(value)) return true;
        return false;
    }
    private String str(String key) { return str(key,""); }
    private String str(String key, String def) {
        String v = p.get(key);
        return v == null || v.trim().isEmpty() ? def : v.trim();
    }
    private boolean yes(String key) { return "true".equalsIgnoreCase(str(key)); }
    private int number(String k, int fallback, int min, int max) {
        if (in(str(k), "", "auto", "original")) return fallback;
        try {
            int n = Integer.parseInt(str(k));
            if (min <= n && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        throw bad("Use a whole number between " + min + " and " + max + " for " + k);
    }
    private double decimal(String k, double fallback, double min, double max) {
        if (in(str(k), "", "auto", "original")) return fallback;
        try {
            double n = Double.parseDouble(str(k));
            if (min <= n && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        throw bad("Check " + k + " (" + min + " to " + max + ")");
    }
    private static String num(double n) { return String.format(Locale.US,"%.6f",n); }

    /** Inclusive start, exclusive end. Removing cuts takes the complement in chronological order. */
    public static List<double[]> ranges(String cuts, double duration, boolean remove) {
        List<double[]> r = new ArrayList<>();
        if (cuts == null || cuts.trim().isEmpty()) return r;
        try {
            for (String section : cuts.split("[,;]")) {
                String[] parts = section.trim().split("-", -1);
                if (parts.length != 2) throw bad("Use start-end times in seconds");
                double from = Double.parseDouble(parts[0].trim());
                double end = parts[1].trim().isEmpty() ? duration : Double.parseDouble(parts[1].trim());
                if (duration>0) end=Math.min(duration,end);
                if (!(from>=0 && end>from && Double.isFinite(end))) throw bad("Each cut must start before it ends, within the file");
                r.add(new double[]{from,end});
            }
        } catch (NumberFormatException e) { throw bad("Use seconds, for example 0-8,12-24"); }
        if (r.isEmpty()) throw bad("Select at least one section");
        if (!remove) return r;
        if (duration<=0) throw bad("Cannot remove sections without a known duration");
        List<double[]> keep = new ArrayList<>();
        r.sort(Comparator.comparingDouble(a -> a[0]));
        double start=0;
        for (double[] a : r) {
            if (start<a[0]) keep.add(new double[]{start,a[0]});
            start = Math.max(start,a[1]);
        }
        if (start<duration) keep.add(new double[]{start,duration});
        if (keep.isEmpty()) throw bad("Cuts would remove the entire file");
        return keep;
    }

    private static String autoV(String f) {
        switch(f) {
            case "webm": return "vp9";
            case "wmv": return "wmv2";
            case "ogv": return "libtheora";
            case "mpeg": case "mpg": case "vob": return "mpeg2video";
            case "gif": return "gif";
            default: return "h264";
        }
    }
    private static String autoA(String f) {
        switch(f) {
            case "3gp": case "3g2": case "mp4": case "mov": case "m4v": case "f4v":
            case "flv": case "ts": case "m4a": case "m4b": case "aac": return "aac";
            case "avi": case "mp3": return "mp3";
            case "webm": case "opus": case "mkv": case "mka": return "opus";
            case "ogg": case "oga": case "ogv": return "vorbis";
            case "mpg": case "mpeg": case "mp2": return "mp2";
            case "asf": case "wmv": case "wma": return "wmav2";
            case "amr": return "libopencore_amrnb";
            case "lbc": case "ilbc": return "libilbc";
            case "spx": return "libspeex";
            case "wv": return "wavpack";
            case "ac3": case "vob": case "mts": case "m2ts": return "ac3";
            case "wav": return "wav16";
            case "aif": case "aiff": return "pcm_s16be";
            case "flac": case "alac": case "eac3": case "dts": return f;
            default: return "aac";
        }
    }
    private static String videoEncoder(String v) {
        switch(v) {
            case "h264": case "h264baseline": case "h264main": case "h264high":
            case "h264high_l4": return "libx264";
            case "hevc": case "h265": return "libx265";
            case "vp8": return "libvpx";
            case "vp9": return "libvpx-vp9";
            case "av1": return "libaom-av1";
            case "svtav1": return "libsvtav1";
            case "prores": return "prores_ks";
            case "xvid": return "libxvid";
            case "mpeg2": return "mpeg2video";
            case "mpeg1": return "mpeg1video";
            default: return v;
        }
    }
    private static String audioEncoder(String a) {
        switch(a) {
            case "mp3": return "libmp3lame";
            case "vorbis": return "libvorbis";
            case "opus": return "libopus";
            case "wav16": case "pcm": return "pcm_s16le";
            case "wav32": return "pcm_s32le";
            case "dts": return "dca";
            case "amr": case "amr_nb": return "libopencore_amrnb";
            case "amr_wb": return "libvo_amrwbenc";
            case "ilbc": case "lbc": return "libilbc";
            case "spx": case "speex": return "libspeex";
            case "wv": return "wavpack";
            default: return a;
        }
    }

    // Normalize variable resolutions, SAR, frame and sample rates, and fill gaps in silent clips.
    private void splice(List<Input> inputs, List<double[]> cuts, boolean video, boolean audio, int track) {
        boolean join = inputs.size()>1;
        int count = join ? inputs.size() : cuts.size();
        Input ref = inputs.get(0);
        int w = ref.width > 1 ? ref.width / 2 * 2 : 1280;
        int h = ref.height > 1 ? ref.height / 2 * 2 : 720;
        StringBuilder concat = new StringBuilder();
        for (int i=0;i<count;i++) {
            int index = join ? i : 0;
            Input src=inputs.get(index);
            String range=join?"": "trim=start="+num(cuts.get(i)[0])+":end="+num(cuts.get(i)[1])+",";
            if (video) {
                String norm=join ? ",scale="+w+":"+h+":force_original_aspect_ratio=decrease:force_divisible_by=2,pad="+w+":"+h+":(ow-iw)/2:(oh-ih)/2,setsar=1,fps="+num(decimal("fps",30,1,480)):"";
                graph.add("["+index+":V:0]"+range+"setpts=PTS-STARTPTS"+norm+"[v"+i+"]");
                concat.append("[v").append(i).append("]");
            }
            if (audio) {
                String label="[a"+i+"]";
                if (join && !src.hasAudio) {
                    if (!(src.duration>0)) throw bad("Silent clips need a known duration");
                    graph.add("anullsrc=r=48000:cl=stereo:d="+num(src.duration)+label);
                } else {
                    String norm=join?",aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo":"";
                    if (join && video && src.duration>0) norm+=",apad,atrim=duration="+num(src.duration);
                    graph.add("["+index+":a:"+track+"]"+(join?"":"a"+range)+"asetpts=PTS-STARTPTS"+norm+label);
                }
                concat.append(label);
            }
        }
        graph.add(concat+"concat=n="+count+":v="+(video?1:0)+":a="+(audio?1:0)+(video?"[video]":"")+(audio?"[audio]":""));
    }

    private List<String> picture(String tool, double speed, int defaultFps) {
        List<String> vf = new ArrayList<>();
        String crop = str("crop");
        if (!crop.isEmpty()) {
            if (!crop.matches("[1-9][0-9]*:[1-9][0-9]*:[0-9]+:[0-9]+")) throw bad("Crop needs width:height:x:y");
            vf.add("crop="+crop);
        }
        double rot=decimal("rotate",0,-Double.MAX_VALUE,Double.MAX_VALUE)%360;
        if (rot<0) rot+=360;
        if (rot==90) vf.add("transpose=clock");
        else if (rot==180) vf.add("hflip,vflip");
        else if (rot==270) vf.add("transpose=cclock");
        else if (rot!=0) {
            // Bound the entire rotated picture, then round up to even dimensions for 4:2:0.
            String angle=Double.toString(Math.toRadians(rot));
            vf.add("rotate="+angle+":ow=ceil(rotw("+angle+")/2)*2:oh=ceil(roth("+angle+")/2)*2:fillcolor=black");
        }
        if (in(str("flip"),"horizontal","both")) vf.add("hflip");
        if (in(str("flip"),"vertical","both")) vf.add("vflip");
        int w=number("width",0,0,16384), h=number("height",0,0,16384);
        if (w%2!=0 || h%2!=0) throw bad("Choose even dimensions");
        if (w>0 || h>0) {
            String scale="scale="+(w>0?w:-2)+":"+(h>0?h:-2);
            if (w>0 && h>0 && !yes("stretch")) scale+=":force_original_aspect_ratio=decrease:force_divisible_by=2,pad="+w+":"+h+":(ow-iw)/2:(oh-ih)/2";
            vf.add(scale+",setsar=1");
        }
        if ("reverse".equals(tool) && !"false".equals(str("reverseVideo"))) vf.add("reverse");
        double fps=decimal("fps",0,0,480);
        if (speed!=1) vf.add("settb=AVTB,setpts=(PTS-STARTPTS)/"+num(speed));
        if (in(tool,"speed","vedit") && yes("smooth")) {
            vf.add("minterpolate=fps="+num(fps>0?fps:60)+":mi_mode=mci:mc_mode=aobmc:me_mode=bidir:vsbmc=1");
        } else if (fps>0 || speed!=1) vf.add("fps="+num(fps>0?fps:defaultFps));
        return vf;
    }
    private List<String> sound(String tool, double speed) {
        List<String> af=new ArrayList<>();
        double volume=decimal("volume",100,0,2000);
        if ("reverse".equals(tool) && yes("reverseAudio")) af.add("areverse");
        if (speed!=1 && !"false".equals(str("slowAudio"))) {
            tempo(af,speed);
        }
        if (volume!=100) af.add("volume="+num(volume/100));
        return af;
    }

    static void tempo(List<String> filters,double speed) {
        while (speed<0.5) {filters.add("atempo=0.5"); speed*=2;}
        while (speed>2) {filters.add("atempo=2"); speed/=2;}
        filters.add("atempo="+num(speed));
    }

    static String toSDR(Input input) {
        String transfer=in(input.transfer,"arib-std-b67","hlg")?"arib-std-b67":"smpte2084";
        return "zscale=pin=bt2020:min=bt2020nc:tin="+transfer+":p=bt2020:t=linear:npl=100,format=gbrpf32,"+
                "zscale=p=bt709,tonemap=tonemap=hable:desat=0,zscale=t=bt709:m=bt709:r=tv,format=yuv420p";
    }

    // All filter names, expressions and labels are fixed here. Values from
    // presets are validated as numbers before becoming part of the graph.
    private void grade(List<String> vf) {
        switch (str("look","auto")) {
            case "mono" -> vf.add("hue=s=0");
            case "sepia" -> vf.add("colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131");
            case "warm" -> vf.add("colorbalance=rm=.10:bm=-.08");
            case "cool" -> vf.add("colorbalance=rm=-.08:bm=.10");
            case "negative" -> vf.add("negate");
            case "vivid" -> vf.add("eq=saturation=1.5:contrast=1.12");
            case "auto" -> {}
            default -> throw bad("Choose a video look");
        }
        double brightness=decimal("brightness",0,-1,1),contrast=decimal("contrast",1,0,3);
        double saturation=decimal("saturation",1,0,3),gamma=decimal("gamma",1,.1,5);
        if (brightness!=0 || contrast!=1 || saturation!=1 || gamma!=1)
            vf.add("eq=brightness="+num(brightness)+":contrast="+num(contrast)+":saturation="+num(saturation)+":gamma="+num(gamma));
        double hue=decimal("hue",0,-180,180),blur=decimal("blur",0,0,30),sharp=decimal("sharpen",0,0,3);
        if (hue!=0) vf.add("hue=h="+num(hue));
        if (blur>0) vf.add("gblur=sigma="+num(blur));
        if (sharp>0) vf.add("unsharp=5:5:"+num(sharp));
        if (yes("vignette")) vf.add("vignette");
    }

    private void fades(List<String> filters, boolean video, double duration, double offset) {
        String prefix=video?"v":"a", name=video?"fade":"afade";
        double in=decimal(prefix+"FadeIn",0,0,3600),out=decimal(prefix+"FadeOut",0,0,3600);
        if (out>0 && !(duration>0)) throw bad("A fade out requires a known duration");
        if (duration>0 && in+out>duration+.001)
            throw bad("The "+(video?"video":"audio")+" fades exceed the edited duration of "+num(duration)+" seconds");
        if (in==0 && out==0) return;
        // Fade timing belongs to the complete edit, even when auditioning from the playhead.
        String pts=video?"setpts":"asetpts";
        if (offset>0) filters.add(pts+"=PTS-STARTPTS+"+num(offset)+"/TB");
        if (in>0) filters.add(name+"=t=in:st=0:d="+num(in));
        if (out>0) filters.add(name+"=t=out:st="+num(Math.max(0,duration-out))+":d="+num(out));
        if (offset>0) filters.add(pts+"=PTS-STARTPTS");
    }

    /** Apply cleanup and EQ to the source, then normalize and fade the final mix. */
    private String editedAudio(String source,int extra,boolean hasMusic,List<String> filters,double duration,double offset,boolean mix) {
        if (source!=null) {
            if (yes("denoise")) filters.add("afftdn=nr=12:nf=-35:tn=1");
            int cutoff=number("highpass",0,0,1000);
            if (cutoff>0) filters.add("highpass=f="+cutoff);
            double bass=decimal("bass",0,-18,18),mids=decimal("mids",0,-18,18),treble=decimal("treble",0,-18,18);
            if (bass!=0) filters.add("bass=f=120:g="+num(bass));
            if (mids!=0) filters.add("equalizer=f=1000:t=q:w=1:g="+num(mids));
            if (treble!=0) filters.add("treble=f=6000:g="+num(treble));
            if (yes("compressor")) filters.add("acompressor=threshold=0.125:ratio=3:attack=10:release=180:makeup=1.5");
            if (hasMusic || !filters.isEmpty()) {
                filters.add("asetpts=PTS-STARTPTS");
                graph.add(source+String.join(",",filters)+"[primary]");
                source="[primary]";
            }
        }
        if (hasMusic) {
            double delay=decimal("musicDelay",0,0,86400);
            if (!(duration>delay)) throw bad("The second track must start before the end of the edit");
            double gain=decimal("musicVolume",40,0,400)/100;
            graph.add("["+extra+":a:0]asetpts=PTS-STARTPTS,volume="+num(gain)
                    +",adelay="+Math.round(delay*1000)+":all=1,apad=whole_dur="+num(duration)
                    +",atrim=duration="+num(duration)+"[music]");
            if (source==null) source="[music]";
            else {
                graph.add(source+"[music]amix=inputs=2:duration=longest:normalize=0[mix]");
                source="[mix]";
            }
        }
        List<String> finish=new ArrayList<>();
        if (yes("normalize")) {
            finish.add("loudnorm=I="+num(decimal("lufs",-16,-35,-5))+":LRA=11:TP=-1.5");
            finish.add("aresample=48000");
        }
        if (yes("limiter") || hasMusic || (mix && !p.containsKey("limiter"))) finish.add("alimiter=limit=0.96:level=0:latency=1");
        fades(finish,false,duration,offset);
        if (!finish.isEmpty()) {
            graph.add(source+String.join(",",finish)+"[master]");
            source="[master]";
        }
        return source.matches("\\[[0-9]+:a:[0-9]+\\]")?source.substring(1,source.length()-1):source;
    }

    /** Keep roughly 320 MiB or less in the reverse filter, whose input is uncompressed. */
    public static int reverseBlocks(Input in) {
        if (in.duration<=0) return 1;
        double bytes = (in.width>0 ? in.width:1920) * (double)(in.height>0?in.height:1080) *
                (in.hdr?3:1.5) * (in.fps>0?in.fps:30);
        return Math.max(1,(int)Math.ceil(in.duration / Math.min(60,320*1024*1024/bytes)));
    }

    private void configureV(String v, Input src, boolean compress) {
        if (v.matches("(pal|ntsc|film)_(vcd|svcd|dvd)")) {
            add("-target",v.replace('_','-'));
            return;
        }
        String enc=videoEncoder(v);
        add("-c:v",enc);
        if ("copy".equals(enc)) return;
        String preset=str("preset","veryfast");
        int kbps=number("vbitrate",0,0,2000000);
        int crf=number("crf",compress?28:23,0,63);
        boolean depth=!preview && (yes("tenbit") || yes("hdr"));
        if (depth && !in(enc,"libx265","libvpx-vp9","libaom-av1","libsvtav1","prores_ks"))
            throw bad("Use HEVC, VP9, AV1 or ProRes for 10-bit video");
        if ("prores_ks".equals(enc)) add("-pix_fmt","yuv422p10le","-profile:v","3");
        else if (!in(enc,"gif","libtheora") && !enc.endsWith("_mediacodec")) add("-pix_fmt",depth?"yuv420p10le":"yuv420p");
        if (depth && src.hdr && in(src.transfer,"arib-std-b67","hlg","smpte2084","pq")) {
            String transfer=in(src.transfer,"arib-std-b67","hlg")?"arib-std-b67":"smpte2084";
            add("-color_primaries","bt2020","-color_trc",transfer,"-colorspace","bt2020nc");
        } else if ("libvpx-vp9".equals(enc) && (src.space==null || in(src.space,"","unknown","gbr","rgb"))) {
            // The Android build can otherwise signal RGB in a subsampled VP9 profile.
            add("-colorspace","unknown");
        }
        if (kbps>0) add("-b:v",kbps+"k");
        switch(enc) {
            case "libx264": case "libx265":
                add("-preset",preset);
                if (kbps==0) add("-crf",""+Math.min(51,crf));
                if ("libx265".equals(enc)) {
                    if (in(format,"mp4","m4v","mov")) add("-tag:v","hvc1");
                    add("-x265-params","pools="+number("threads",4,1,64)+":log-level=error");
                } else {
                    if ("h264baseline".equals(v)) add("-profile:v","baseline");
                    if ("h264main".equals(v)) add("-profile:v","main");
                    if (in(v,"h264high","h264high_l4")) add("-profile:v","high");
                    if ("h264high_l4".equals(v)) add("-level:v","4.2");
                }
                break;
            case "libaom-av1":
                if (!in(format,"mp4","m4v","mkv","webm"))
                    throw bad("Choose MP4, MKV or WebM for AV1 video.");
                // Full lookahead can retain dozens of uncompressed frames. Keep
                // the default bounded on phones, especially for 4K 10-bit jobs.
                int effort=switch(preset) {
                    case "ultrafast","superfast","veryfast" -> 8;
                    case "faster" -> 7;
                    case "fast" -> 6;
                    case "medium" -> 5;
                    case "slow" -> 4;
                    case "slower" -> 3;
                    case "veryslow" -> 2;
                    default -> 8;
                };
                if (kbps==0) add("-crf",""+number("crf",compress?40:32,0,63),"-b:v","0");
                add("-cpu-used",""+effort,"-row-mt","1","-lag-in-frames",effort>=7?"8":"16");
                if (in(format,"mp4","m4v")) add("-tag:v","av01");
                break;
            case "libvpx": case "libvpx-vp9":
                if (kbps==0) add("-crf",""+Math.max(4,crf),"-b:v",enc.equals("libvpx")?"2500k":"0");
                add("-cpu-used",in(preset,"slow","veryslow")?"3":"6");
                if (!enc.equals("libvpx")) add("-row-mt","1");
                break;
            case "libsvtav1":
                if (kbps==0) add("-crf",""+crf);
                add("-preset","9");
                break;
            case "gif": case "prores_ks": break;
            case "libtheora":
                if (kbps==0) add("-q:v","7");
                break;
            default:
                if (kbps==0) add("-b:v","4000k");
        }
        add("-threads:v",""+number("threads",4,1,64));
    }
    static boolean aviAudioAllowed(String video,String audio) {
        if ("aac".equals(audio)) return !"mpeg1video".equals(video);
        return !"flac".equals(audio) || !in(video,"mpeg4","mpeg1video","vp9","vp8","libxvid","xvid");
    }
    static String bitrates(String format,String codec,String rate,String channels) {
        String enc=audioEncoder(codec.equals("auto")?autoA(format):codec);
        String common="auto 32 48 56 64 80 96 112 128 160";
        switch(enc) {
            case "libvorbis":
                return in(rate,"","auto","44100","48000") && in(channels,"","auto","1","2")?common+" 192 224":"auto";
            case "libopus":return common+" 192 224 256"+(in(channels,"2","4","6","8")?" 320 384 510":"");
            case "mp2":return common+(in(rate,"16000","22050","24000")?"":" 192 224 256 320 384");
            case "dca":return "auto 160 192 224 256 320 384 512 768 1024 1536";
            case "libmp3lame":return common+(in(rate,"8000","11025","12000","16000","22050","24000")?"":" 192 224 256 320");
            case "aac":case "ac3":case "eac3":case "wmav1":case "wmav2":return common+" 192 224 256 320 384 512 custom";
            default:return "auto";
        }
    }
    static String audioChoices(String format,String codec,String key) {
        String enc=audioEncoder(codec.equals("auto")?autoA(format):codec);
        if (in(enc,"libopencore_amrnb","libvo_amrwbenc","libilbc","libspeex")) return "auto";
        if (key.equals("channels")) {
            if (in(enc,"libmp3lame","mp2","wmav1","wmav2","adpcm_ms","adpcm_ima_wav")) return "auto 1 2";
            if (in(enc,"ac3","eac3","dca")) return "auto 1 2 4 6";
            return "auto 1 2 4 6 8";
        }
        if (key.equals("samplerate")) {
            String standard="auto 8000 11025 12000 16000 22050 24000 32000 44100 48000";
            switch(enc) {
                case "aac":return "auto 7350"+standard.substring(4)+" 64000 88200 96000";
                case "libmp3lame":case "dca":case "wmav1":case "wmav2":return standard;
                case "libopus":return "auto 8000 12000 16000 24000 48000";
                case "ac3":case "eac3":return "auto 32000 44100 48000";
                case "mp2":return "auto 16000 22050 24000 32000 44100 48000";
                default:return standard+" 88200 96000 192000 custom";
            }
        }
        switch(enc) {
            case "libmp3lame":return "auto s16p s32p fltp";
            case "alac":return "auto s16p s32p";
            case "wavpack":return "auto u8p s16p s32p fltp";
            case "flac":return "auto s16 s32";
            case "libopus":return "auto s16 flt";
            default:return "auto";
        }
    }
    private void configureA(String a) {
        String enc=audioEncoder(a);
        add("-c:a",enc);
        if ("copy".equals(a)) return;
        if (enc.equals("libopencore_amrnb")) { add("-ar","8000","-ac","1","-b:a","12200"); return; }
        if (enc.equals("libvo_amrwbenc")) { add("-ar","16000","-ac","1","-b:a","23850"); return; }
        if (enc.equals("libilbc")) { add("-ar","8000","-ac","1"); return; }
        if (enc.equals("libspeex")) { add("-ar","16000","-ac","1"); return; }
        String rates=bitrates("",a,str("samplerate"),str("channels"));
        if (!preview && !rates.equals("auto") && !rates.endsWith(" custom") && !in(str("abitrate"),"","auto","original") && !(rates+" ").contains(" "+str("abitrate")+" "))
            throw bad("Choose Auto or a listed bitrate for "+a);
        int vbr=preview?-1:number("vbr",-1,-1,9);
        if (enc.equals("libvorbis") && vbr<0 && (in(str("abitrate"),"","auto","original") || rates.equals("auto"))) vbr=4;
        if (vbr>=0 && in(enc,"libmp3lame","libvorbis","aac","libopus")) {
            if (enc.equals("libopus")) add("-vbr","on","-b:a",number("abitrate",192,6,510)+"k");
            else if (enc.equals("aac")) add("-q:a",num(2.0-0.18*vbr));
            else add("-q:a",""+(enc.equals("libvorbis")?9-vbr:vbr));
        } else if (!enc.startsWith("pcm_") && !enc.startsWith("adpcm_") && !in(enc,"flac","alac","wavpack")) {
            int base=enc.equals("mp2")?128:in(enc,"ac3","eac3")?384:enc.equals("dca")?768:in(enc,"wmav1","wmav2")?128:192;
            add("-b:a",number("abitrate",base,1,6144)+"k");
        }
        if (enc.equals("dca")) add("-strict","-2");
        if (!preview) for (String key:new String[]{"samplerate","channels","samplefmt"}) {
            String value=str(key), choices=audioChoices("",a,key);
            if (in(value,"","auto","original","0") || (choices+" ").contains(" "+value+" ")) continue;
            if (choices.endsWith(" custom") && value.matches("[0-9]{1,6}") && Integer.parseInt(value)<=384000) continue;
            throw bad("Unsupported "+key+" for "+a+". Choose Auto or a listed value.");
        }
        int sr=number("samplerate",0,0,384000);
        if (sr>0) add("-ar",""+sr);
        int channels=number("channels",0,0,8);
        if (channels==4 && in(enc,"libopus","libvorbis")) add("-channel_layout:a","quad");
        else if (channels>0) add("-ac",""+channels);
        if (!preview && !in(str("samplefmt"),"","auto","original")) add("-sample_fmt",str("samplefmt"));
    }

    private void open(String path, double start, double length) {
        if (start>0) add("-ss",num(start));
        if (length>0) add("-t",num(length));
        add("-protocol_whitelist","file,pipe,crypto,data,concat,subfile,saf","-i",path);
    }
    private void loopAudio(String path,double duration) {
        double skip=decimal("musicSeek",0,0,86400);
        double length=decimal("musicDuration",0,0,Double.MAX_VALUE)-skip;
        if (!(duration>0 && length>0)) throw bad("Looping requires a known duration and a start before the end of the track");
        if (length>=duration) { open(path,skip,duration); return; }
        // A finite playlist avoids FFmpegKit hanging at the end of a looping input.
        String file=new java.io.File(path).getAbsolutePath().replace(java.io.File.separatorChar,'/');
        if (file.matches("(?s).*\\p{Cntrl}.*")) throw bad("Invalid track path");
        String entry="file 'file:"+file.replace("'","'\\''")+"'\n"+(skip>0?"inpoint "+num(skip)+"\n":"");
        int repeats=(int)Math.ceil(duration/length);
        if (repeats>16384 || (long)entry.length()*repeats>1048576) throw bad("Choose a longer track or a shorter edit");
        String list=Base64.getEncoder().encodeToString(entry.repeat(repeats).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        add("-f","concat","-safe","0","-protocol_whitelist","file,data","-t",num(duration),"-i","data:application/octet-stream;base64,"+list);
    }
    private String map(boolean complex, boolean video, String source, List<String> filters) {
        String type=video?"video":"audio";
        if (filters.isEmpty()) return complex?"["+type+"]":source;
        graph.add("["+(complex?type:source)+"]"+String.join(",",filters)+"["+type+"out]");
        return "["+type+"out]";
    }
    private String[] plan(String tool,List<Input> inputs,Map<String,String> opts,String out,Tracks project) {
        p=opts;
        Input src=inputs.get(0);
        boolean editor=in(tool,"vedit","aedit");
        boolean video=!in(tool,"audio","aedit","acut","ajoin","extract");
        boolean join=in(tool,"join","ajoin","intro");
        boolean reverse="reverse".equals(tool);
        if (join && inputs.size()<2) throw bad("Choose at least two files to join");
        boolean mix=project!=null;
        if (mix) {
            if (!editor || video!=project.video) throw bad("Open the matching multitrack editor");
            project.validate(inputs);
            src=project.canvas(inputs);
        } else if (!join && inputs.size()>1) throw bad("Convert these files separately");
        preview=yes("preview");
        format=preview?(video?"mp4":"m4a"):str("format",video?"mp4":"mp3").toLowerCase(Locale.US);
        String vc=preview?"h264":str("vcodec","auto");
        // Old software presets must avoid the bundled Kvazaar's native abort on repeated exports.
        if ("libkvazaar".equals(vc)) vc="h265";
        String ac=preview?"aac":str("acodec","auto");
        boolean muted=yes("mute") || str("acodec").equals("none") || format.equals("gif");
        String external=!mix && (video || editor) && !muted?str("externalAudio"):"";
        String overlay=editor && video?str("overlayPng"):"";
        String sub=!mix && video && !preview?str("externalSub"):"";
        boolean audio=false;
        if (mix) audio=src.hasAudio;
        else for(Input i:inputs) audio |= i.hasAudio;
        if (!video && !audio) throw bad("The source has no audio track");
        boolean original=audio && !muted && (external.isEmpty() || (editor?!yes("replaceMusic"):yes("addAudio")));
        audio=original || !external.isEmpty();
        if (!video && !audio) throw bad("Select an audio codec");
        int track=mix?0:number("atrack",0,0,1024);
        int subtitle=preview || mix?-1:number("strack",-1,-1,1024);
        double speed=tool.equals("speed")?decimal("speed",0.5,0.05,32):!video||editor?decimal("speed",1,0.05,32):1;
        List<double[]> cuts=mix?List.of():ranges(str("ranges"),src.duration,yes("remove"));
        double edited=cuts.isEmpty()?src.duration:0;
        for(double[] r:cuts) edited+=r[1]-r[0];
        double seek=mix && preview?decimal("previewFrom",0,0,edited):0;
        if (mix && seek>=edited) throw bad("Move the playhead before the end of the project");
        double end=mix && preview?Math.min(edited,seek+decimal("previewSeconds",5,.01,86400)*speed):edited;
        double offset=seek/speed;
        edited/=speed;
        if (!cuts.isEmpty() && (join || reverse)) throw bad("Cut the source before joining or reversing");
        boolean complex=mix || join || cuts.size()>1;
        if (complex && (subtitle>=0 || !sub.isEmpty())) throw bad("Add subtitles after joining sections");
        boolean fast=yes("fast") && !preview && !complex && in(tool,"cut","acut");
        List<String> vf=video?picture(tool,speed,mix?project.fps:30):new ArrayList<>();
        List<String> af=audio?sound(tool,speed):new ArrayList<>();
        List<String> videoFades=new ArrayList<>();
        if (editor && video) {
            grade(vf);
            fades(videoFades,true,edited,offset);
            if (overlay.isEmpty()) vf.addAll(videoFades);
            if (speed!=1 && (subtitle>=0 || !sub.isEmpty())) throw bad("Apply subtitles after changing playback speed");
        }
        if (vc.equals("auto")) {
            if (fast && vf.isEmpty() && !yes("tenbit") && !yes("hdr")) vc="copy";
            else if ((yes("tenbit") || yes("hdr")) && in(format,"mp4","m4v","mov","mkv","ts","m2ts","mts")) vc="hevc";
            else vc=autoV(format);
        }
        if (video && !vc.equals("copy") && src.hdr && (preview || (!yes("hdr") && !yes("tenbit"))) &&
                in(src.transfer,"arib-std-b67","hlg","smpte2084","pq")) {
            vf.add(toSDR(src));
        }
        if (video && in(vc,"hevc","h265") && in(format,"avi","asf"))
            throw bad("Choose MP4 or MKV for HEVC, or H.264 for AVI and ASF");
        if (video && in(vc,"hevc","h265") && ((src.width|src.height)%2!=0 || !str("crop").isEmpty()))
            vf.add("pad=ceil(iw/2)*2:ceil(ih/2)*2:0:0");
        if (ac.equals("auto")) ac=fast && af.isEmpty()?"copy":autoA(format);
        if (audio && video && format.equals("avi") && !aviAudioAllowed(vc.equals("copy")?src.vcodec:vc,ac.equals("copy")?src.acodec:ac))
            throw bad("Choose MP3 audio or H.264 video for this AVI export");
        if (audio && in(format,"ts","m2ts","mts") && (ac.equals("alac") || (ac.equals("copy") && "alac".equals(src.acodec))))
            throw bad("Choose AAC for transport streams or use MKV for Apple Lossless");
        if (video && vc.equals("copy") && (complex || !overlay.isEmpty() || !vf.isEmpty() || ((yes("tenbit") || yes("hdr")) && !src.hdr) || number("vbitrate",0,0,2000000)>0))
            throw bad("Choose a video encoder instead of Copy for these edits");
        if (audio && ac.equals("copy") && ((complex && original) || !af.isEmpty() || number("samplerate",0,0,384000)>0 || number("channels",0,0,8)>0))
            throw bad("Choose an audio encoder instead of Copy for these edits");
        add("-hide_banner","-nostdin","-y","-filter_complex_threads",""+number("threads",3,1,64));
        double start=0,length=0,secondStart=0;
        boolean splitAudio=false;
        if (cuts.size()==1) {
            start=cuts.get(0)[0];
            length=cuts.get(0)[1]-start;
        }
        if (reverse) {
            boolean reverseV=!"false".equals(str("reverseVideo"));
            int n=reverseBlocks(src);
            if (!(src.duration>0)) throw bad("Reversing needs a known duration");
            int block=number("reverseBlock",0,0,n-1);
            if (n>1 && !preview && reverseV && str("reverseBlock").isEmpty())
                throw bad("Reverse this file in smaller blocks");
            length=(preview?Math.min(src.duration,Math.min(5,src.duration/n)):src.duration/n);
            double forward=preview?0:block*length;
            double backward=Math.max(0,src.duration-forward-length);
            start=reverseV?backward:forward;
            secondStart=yes("reverseAudio")?backward:forward;
            splitAudio=original && Math.abs(secondStart-start)>0.00001;
        }
        int next=0,audioInput=0;
        if (mix) {
            for(MixGraph.Read read:MixGraph.plan(project,inputs,graph,original,seek,end)) {
                // Each clip seeks independently. Cap decoder threads per open clip on phones.
                if (!read.picture()) add("-vn");
                else if ("av1".equals(read.input().vcodec)) add("-c:V:0","libdav1d");
                if (!read.sound()) add("-an");
                add("-sn","-dn","-threads","1");
                open(read.input().path,read.seek(),read.seconds());
                next++;
            }
        } else for(Input input:inputs) {
            // Select the bundled CPU decoder for the first real video stream
            // only. A cover image or another clip may use a different codec.
            if (video && !"copy".equals(vc) && "av1".equals(input.vcodec))
                add("-c:V:0","libdav1d","-threads:V:0",""+number("threads",4,1,64));
            open(input.path,start,length);
            next++;
        }
        if (splitAudio) { audioInput=next++; open(src.path,secondStart,length); }
        int extraIndex=next;
        if (!external.isEmpty()) {
            if (editor && yes("musicLoop")) loopAudio(external,edited);
            else open(external,editor?decimal("musicSeek",0,0,86400):secondStart,editor?edited:reverse?length:0);
            next++;
        }
        if (!sub.isEmpty()) open(sub,start,length);
        int overlayIndex=next+(sub.isEmpty()?0:1);
        if (!overlay.isEmpty()) open(overlay,0,0);
        if (complex && !mix) splice(inputs,cuts,video,original,track);
        String videoMap=video?map(complex,true,"0:V:0",vf):null;
        if (!overlay.isEmpty()) {
            String pos=switch(str("captionPosition","bottom")){
                case "top" -> "H*0.06";
                case "middle" -> "(H-h)/2";
                default -> "H*0.94-h";
            };
            String srcLabel=videoMap.startsWith("[")?videoMap:"["+videoMap+"]";
            double from=decimal("captionStart",0,0,86400),until=decimal("captionEnd",0,0,86400);
            if ((until>0 && until<=from) || (edited>0 && from>=edited)) throw bad("Check the title start and end times");
            String clock=offset>0?"t+"+num(offset):"t";
            String when=until>0?"between("+clock+","+num(from)+","+num(until)+")":"gte("+clock+","+num(from)+")";
            graph.add(srcLabel+"["+overlayIndex+":v:0]overlay=x=(W-w)/2:y="+pos+":enable='"+when+"'"
                    +(videoFades.isEmpty()?"":","+String.join(",",videoFades))+"[captioned]");
            videoMap="[captioned]";
        }
        String audioMap,extraMap=null;
        if (editor && audio) {
            String source=original?(complex?"[audio]":"[0:a:"+track+"]"):null;
            audioMap=editedAudio(source,extraIndex,!external.isEmpty(),af,edited,offset,mix);
            if (audioMap.startsWith("[") && ac.equals("copy")) throw bad("Choose an audio encoder instead of Copy for these edits");
        } else {
            audioMap=original?map(complex,false,audioInput+":a:"+track,af):null;
            extraMap=external.isEmpty()?null:map(false,false,extraIndex+":a:0",original?new ArrayList<>():af);
        }
        if (!graph.isEmpty()) add("-filter_complex",String.join(";",graph));
        if (video) add("-map",videoMap); else add("-vn");
        if (audioMap!=null) add("-map",audioMap);
        if (extraMap!=null) add("-map",extraMap);
        if (!audio) add("-an");
        if (video && (subtitle>=0 || !sub.isEmpty())) {
            if (subtitle>=0) add("-map","0:s:"+subtitle);
            if (!sub.isEmpty()) add("-map",next+":s:0");
            if (in(format,"mp4","m4v","mov")) add("-c:s","mov_text");
            else if (format.equals("webm")) add("-c:s","webvtt");
            else if (format.equals("mkv")) add("-c:s","srt");
            else throw bad("Choose MP4, MKV, MOV or WebM for subtitles");
        } else add("-sn");
        if (video) configureV(vc,src,"compress".equals(tool));
        if (audio && !(video && vc.matches("(pal|ntsc|film)_(vcd|svcd|dvd)"))) configureA(ac);
        double cap=0;
        if (reverse || fast) cap=length;
        if ((!external.isEmpty() || speed!=1 || !sub.isEmpty()) && !join && !reverse) {
            cap=edited;
        }
        if (mix) cap=(end-seek)/speed;
        else if (preview) cap=cap>0?Math.min(5,cap):5;
        if (cap>0) add("-t",num(cap));
        if (fast) add("-avoid_negative_ts","make_zero");
        if (yes("stripMetadata")) add("-map_metadata","-1");
        for(String key:new String[]{"title","artist","album","genre","year","comment","composer","track"}) {
            if (!str(key).isEmpty()) add("-metadata",(key.equals("year")?"date":key)+"="+str(key));
        }
        if (in(format,"mp4","m4v","mov","m4a","m4b","alac")) add("-movflags","+faststart");
        if (in(format,"m4v","mp4")) add("-f","mp4");
        if (in(format,"m4a","alac","m4b")) add("-f","ipod");
        if (in(format,"m2ts","mts","ts")) add("-f","mpegts");
        if (format.equals("m2ts")) add("-mpegts_m2ts_mode","1");
        if (format.equals("aac")) add("-f","adts");
        if (in(format,"wma","asf") && !video) add("-f","asf");
        if (in(format,"lbc","ilbc")) add("-f","ilbc");
        add(out);
        return args.toArray(new String[0]);
    }
}
