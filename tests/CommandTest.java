// Run from an empty temporary directory with FFmpeg and ffprobe in PATH.
// javac -d . /path/to/java/Commands.java /path/to/tests/CommandTest.java
// java CommandTest
import com.plasticbuild.prism.Commands;
import com.plasticbuild.prism.Commands.Input;
import java.util.*;
import java.io.*;
import java.nio.file.*;

public final class CommandTest {
    static int n=0, failures=0;
    static Input main=source("source 1.mp4",true,320,240);
    static Input other=source("source 2.mp4",false,240,320);
    static List<Input> one=List.of(main), both=List.of(main,other);
    static Input source(String name,boolean audio,int width,int height){
        Input in=new Input();
        in.path=name; in.hasAudio=audio; in.duration=2; in.width=width; in.height=height; in.fps=24;
        return in;
    }
    static void run(List<String> args)throws Exception{
        Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
        String s=new String(p.getInputStream().readAllBytes());
        if(p.waitFor()!=0) throw new Exception(String.join(" ",args)+"\n"+s);
    }
    static void test(List<Input> files, String tool,String fmt,double expected,String... opts)throws Exception{
        n++;
        Map<String,String> p=new HashMap<>();
        p.put("format",fmt);
        for(String x:opts){
            String[] fields=x.split("=",2);
            p.put(fields[0], fields[1]);
        }
        String out="out."+fmt;
        List<String> args=new ArrayList<>(List.of("ffmpeg","-loglevel","error"));
        try {
            args.addAll(Arrays.asList(Commands.build(tool,files,p,out)));
            run(args);
            if(Files.size(Path.of(out))==0) throw new Exception("Empty output");
            String duration;
            if("aac".equals(fmt)){
                // Raw ADTS has no duration header. Measure decoded samples instead of the bitrate estimate.
                run(List.of("ffmpeg","-v","error","-xerror","-y","-i",out,"-ac","1","-ar","48000","-f","s16le","decoded.pcm"));
                duration=Double.toString(Files.size(Path.of("decoded.pcm"))/96000.0);
            }else{
                Process check=new ProcessBuilder("ffprobe","-v","error","-show_entries","format=duration","-of","csv=p=0",out).start();
                duration=new String(check.getInputStream().readAllBytes()).trim();
                if(check.waitFor()!=0) throw new Exception("Probe failed");
            }
            if(expected>0 && Math.abs(Double.parseDouble(duration)-expected)>0.28) throw new Exception("Expected "+expected+" seconds, found "+duration);
            if("webm".equals(fmt)&&!p.containsKey("vcodec"))
                run(List.of("ffmpeg","-v","error","-xerror","-i",out,"-map","0:V:0","-f","null","-"));
            if("av1".equals(p.get("vcodec"))||"av1".equals(files.get(0).vcodec)||"hevc".equals(p.get("vcodec"))){
                Process inspect=new ProcessBuilder("ffprobe","-v","error","-select_streams","v:0","-show_entries",
                        "stream=codec_name,pix_fmt","-of","csv=p=0",out).start();
                String actual=new String(inspect.getInputStream().readAllBytes()).trim();
                String want=p.get("vcodec")+","+("true".equals(p.get("tenbit"))?"yuv420p10le":"yuv420p");
                if(inspect.waitFor()!=0 || !actual.equals(want)) throw new Exception("Expected "+want+", found "+actual);
                run(List.of("ffmpeg","-v","error","-xerror","-i",out,"-map","0:V:0","-f","null","-"));
            }
            if(p.containsKey("rotate") && !p.containsKey("width") && files.size()==1) {
                double rad=Math.toRadians(Double.parseDouble(p.get("rotate"))%360);
                double cos=Math.abs(Math.cos(rad)),sin=Math.abs(Math.sin(rad));
                Input in=files.get(0);
                int w=2*(int)Math.ceil((in.width*cos+in.height*sin)/2-1e-8);
                int h=2*(int)Math.ceil((in.width*sin+in.height*cos)/2-1e-8);
                Process dims=new ProcessBuilder("ffprobe","-v","error","-select_streams","v:0","-show_entries","stream=width,height","-of","csv=p=0",out).start();
                String actual=new String(dims.getInputStream().readAllBytes()).trim();
                if(dims.waitFor()!=0 || !actual.equals(w+","+h)) throw new Exception("Expected "+w+"x"+h+" frame, found "+actual);
            }
            System.out.println("PASS "+n+" "+tool+" "+fmt+" "+Arrays.toString(opts)+" "+duration);
        } catch(Exception e) { failures++; System.out.println("FAIL "+n+" "+tool+" "+fmt+" "+Arrays.toString(opts)+" "+e.getMessage()); }
    }
    public static void main(String[] a)throws Exception{
        run(List.of("ffmpeg","-v","error","-y","-f","lavfi","-i","testsrc2=s=320x240:r=24:d=2","-f","lavfi","-i","sine=sample_rate=48000:duration=2","-c:v","libx264","-c:a","aac",main.path));
        run(List.of("ffmpeg","-v","error","-y","-f","lavfi","-i","testsrc2=s=240x320:r=30:d=2","-c:v","libx264",other.path));
        Files.writeString(Path.of("my sub.srt"),"1\n00:00:00,000 --> 00:00:01,000\nHello\n");
        run(List.of("ffmpeg","-v","error","-y","-f","lavfi","-i","color=white:s=100x18","-frames:v","1","title.png"));
        String music="externalAudio="+main.path;
        test(one,"vedit","mp4",2);
        test(one,"vedit","mp4",1.6,"speed=1.25","look=mono","brightness=0.03","vFadeIn=0.15","vFadeOut=0.2");
        test(one,"aedit","wav",2,"bass=3","mids=-2","treble=1","normalize=true","aFadeIn=0.15","aFadeOut=0.2");
        test(one,"aedit","mp3",.8,"ranges=0-0.4,0.6-1","volume=85","limiter=true","highpass=70","denoise=true","compressor=true",music);
        test(one,"vedit","mp4",1,"ranges=0.25-0.75,1.25-1.75","volume=40",music,"musicVolume=75","musicSeek=0.2",
                "musicDelay=0.1","overlayPng=title.png","captionPosition=top","captionStart=0.1","captionEnd=0.8","vFadeOut=0.3","aFadeIn=0.3");
        test(one,"vedit","mp4",4,"speed=0.5","musicLoop=true","musicDuration=2","replaceMusic=true",music,"overlayPng=title.png","captionPosition=middle");
        test(List.of(other),"vedit","mp4",2,music,"musicDelay=0.1");
        test(List.of(other),"vedit","mp4",2,"overlayPng=title.png");
        test(one,"aedit","flac",1.5,"ranges=.25-1.75","replaceMusic=true",music);
        test(one,"aedit","m4a",1.5,"ranges=.25-1.75","replaceMusic=true",music,"musicDelay=0.2","musicSeek=1");
        test(one,"aedit","m4a",1.5,"ranges=.25-1.75","acodec=copy");
        test(one,"aedit","wav",1.5,"ranges=.25-1.75");
        for (String look:List.of("warm","cool","mono","sepia","negative","vivid"))
            test(one,"vedit","mp4",2,"look="+look,"gamma=1.3","hue=12","blur=1.2","sharpen=2","vignette=true");
        for(String angle:List.of("-32.5","113","-450")) test(one,"convert","mp4",2,"rotate="+angle);
        test(one,"convert","mp4",2,"vcodec=copy","acodec=copy");
        test(one,"cut","mp4",0.75,"ranges=0.25-1");
        test(one,"cut","mp4",1,"ranges=0.25-0.75,1.25-1.75");
        test(one,"cut","mp4",1,"ranges=0.5-1.5","remove=true");
        test(one,"acut","wav",1,"ranges=0.5-1.5","remove=true");
        test(one,"cut","mp4",0,"ranges=0.25-0.75","fast=true");
        test(one,"speed","mp4",4,"speed=0.5");
        test(one,"speed","mp4",1,"speed=2");
        test(one,"speed","mp4",4,"speed=0.5","smooth=true","fps=30");
        test(one,"reverse","mp4",2,"reverseAudio=true");
        test(one,"reverse","mp4",2,"reverseVideo=false","reverseAudio=true");
        test(one,"compress","mp4",2,"vbitrate=300");
        test(one,"convert","mp4",2,"rotate=90","width=320","height=320","flip=vertical","crop=200:120:0:0");
        test(both,"intro","mp4",4);
        test(List.of(other,main,other),"join","mp4",6,"rotate=90");
        test(List.of(main,main),"ajoin","mp3",4,"volume=50");
        test(one,"extract","mp3",2,"title=Tag 1","artist=Test","channels=2","samplerate=44100");
        test(one,"convert","mp4",2,"externalAudio="+main.path,"addAudio=true","externalSub=my sub.srt");
        test(List.of(other),"convert","mp4",2,"externalAudio="+main.path);
        test(one,"convert","mp4",2,"vcodec=hevc","tenbit=true");
        Input odd=source("odd.mp4",false,321,241);
        run(List.of("ffmpeg","-v","error","-y","-f","lavfi","-i","testsrc=s=321x241:r=24:d=2","-c:v","libx264","-pix_fmt","yuv444p",odd.path));
        test(List.of(odd),"convert","mp4",2,"vcodec=hevc");
        test(one,"convert","mp4",2,"vcodec=av1","tenbit=true");
        Input av1=source("input-av1.mp4",true,320,240);
        av1.vcodec="av1";
        Files.copy(Path.of("out.mp4"),Path.of(av1.path),StandardCopyOption.REPLACE_EXISTING);
        test(List.of(av1),"convert","mp4",2,"vcodec=h264");
        test(one,"convert","mp4",2,"vcodec=av1","preset=faster");
        test(one,"convert","mkv",2,"vcodec=av1","vbitrate=280");
        test(one,"convert","webm",2,"vcodec=av1","tenbit=true","crf=35");
        for(String f:"3gp avi f4v flv m4v mkv mov mp4 mpeg mpg webm wmv asf m2ts ogv mts ts vob".split(" ")) test(one,"convert",f,2);
        for(String f:"mp3 m4a aac ogg opus wav flac alac ac3 eac3 wma mp2 aiff dts spx wv mka asf m4b".split(" ")) test(one,"audio",f,2);
        for(String target:"pal_vcd film_svcd ntsc_dvd".split(" ")) test(one,"convert","mpg",2,"vcodec="+target);
        test(one,"audio","mp3",4,"speed=0.5","vbr=3");
        test(one,"audio","m4a",1,"speed=2","vbr=1");
        test(one,"audio","ogg",2,"vbr=4");
        test(one,"convert","mp4",2,"tenbit=true");
        main.hdr=true;
        main.transfer="hlg";
        test(one,"convert","mp4",2,"preview=true","hdr=true");
        test(one,"convert","mp4",2,"hdr=true");
        main.transfer="pq";
        test(one,"convert","mp4",2,"preview=true","hdr=true");
        test(one,"convert","mp4",2,"hdr=true");
        System.out.println(n+" tests, "+failures+" failures");
        if(failures>0) System.exit(1);
    }
}
